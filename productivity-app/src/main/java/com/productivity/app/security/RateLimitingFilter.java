package com.productivity.app.security;

import com.productivity.core.security.XmlSecurityConfig;
import com.productivity.core.security.XmlSecurityConfig.RateLimitRule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sliding Window In-Memory Rate Limiting Filter driven by security-config.xml,
 * implementing recommendations from Anthropic Cybersecurity Skill:
 * implementing-api-rate-limiting-and-throttling (NIST CSF PR.PS-01, PR.DS-10; MITRE ATT&CK T1190, T1110).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RateLimitingFilter extends OncePerRequestFilter {

    private final boolean rateLimitEnabled;

    // Map: clientKey -> (endpointRuleKey -> timestamps of requests)
    private final Map<String, Map<String, Deque<Long>>> requestBuckets = new ConcurrentHashMap<>();

    public RateLimitingFilter(@Value("${app.security.rate-limit.enabled:true}") boolean rateLimitEnabled) {
        this.rateLimitEnabled = rateLimitEnabled;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
            return false;
        }
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return isStaticAssetPath(path);
    }

    static boolean isStaticAssetPath(String path) {
        if (path == null || path.contains("..") || path.contains(";")) {
            return false;
        }
        return path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.startsWith("/images/")
                || path.startsWith("/webjars/")
                || "/favicon.ico".equals(path)
                || "/maintenance".equals(path)
                || "/maintenance.html".equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        XmlSecurityConfig config = XmlSecurityConfig.getInstance();
        if (!rateLimitEnabled || !config.isRateLimitingEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientKey = resolveClientKey(request);
        String uri = request.getRequestURI();
        String method = request.getMethod();

        RateLimitRule rule = config.findMatchingRateLimitRule(uri, method);
        int maxRequests = rule.limit();
        int windowSeconds = rule.windowSeconds();
        long windowMillis = windowSeconds * 1000L;
        long now = System.currentTimeMillis();

        String ruleKey = rule.method() + ":" + rule.path();
        Map<String, Deque<Long>> clientRules = requestBuckets.computeIfAbsent(clientKey, k -> new ConcurrentHashMap<>());
        Deque<Long> timestamps = clientRules.computeIfAbsent(ruleKey, k -> new ArrayDeque<>());

        boolean allowed;
        int remaining;
        long oldestTimestamp = now;
        long resetSeconds;

        synchronized (timestamps) {
            // Evict timestamps outside the sliding window
            long cutoff = now - windowMillis;
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }

            if (timestamps.size() < maxRequests) {
                timestamps.addLast(now);
                allowed = true;
                remaining = maxRequests - timestamps.size();
            } else {
                allowed = false;
                remaining = 0;
            }

            if (!timestamps.isEmpty()) {
                oldestTimestamp = timestamps.peekFirst();
            }
            long windowExpiryMillis = oldestTimestamp + windowMillis;
            resetSeconds = Math.max(1, (windowExpiryMillis - now) / 1000);
        }

        // Standard Rate-Limit HTTP response headers
        response.setHeader("X-RateLimit-Limit", String.valueOf(maxRequests));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));
        response.setHeader("X-RateLimit-Reset", String.valueOf(resetSeconds));

        if (!allowed) {
            response.setStatus(429); // HTTP 429 Too Many Requests
            response.setHeader("Retry-After", String.valueOf(resetSeconds));

            String description = rule.description() != null && !rule.description().isBlank()
                    ? rule.description()
                    : "Global Default";
            String waitUnit = resetSeconds == 1 ? "second" : "seconds";

            String accept = request.getHeader("Accept");
            if (accept != null && accept.contains("application/json")) {
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write(String.format(
                        "{\"error\":\"too_many_requests\",\"scope\":\"%s\",\"message\":\"Rate limit exceeded for %s. Try again in %d %s.\",\"retry_after\":%d}",
                        escapeJson(description), escapeJson(description), resetSeconds, waitUnit, resetSeconds));
            } else {
                response.setContentType("text/html;charset=UTF-8");
                response.getWriter().write(buildRateLimitHtml(description, resetSeconds, waitUnit));
            }
            return;
        }

        // Periodic cleanup of stale buckets if size grows
        if (requestBuckets.size() > 5000) {
            long staleCutoff = now - Math.max(windowMillis, 300_000L);
            requestBuckets.entrySet().removeIf(entry -> {
                Map<String, Deque<Long>> rules = entry.getValue();
                rules.entrySet().removeIf(ruleEntry -> {
                    Deque<Long> q = ruleEntry.getValue();
                    synchronized (q) {
                        while (!q.isEmpty() && q.peekFirst() <= staleCutoff) {
                            q.pollFirst();
                        }
                        return q.isEmpty();
                    }
                });
                return rules.isEmpty();
            });
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientKey(HttpServletRequest request) {
        return request.getRemoteAddr();
    }

    private String buildRateLimitHtml(String description, long resetSeconds, String waitUnit) {
        String safeDescription = escapeHtml(description);
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>429 · Too Many Requests</title>
                  <script>
                    (function() {
                      try {
                        var saved = localStorage.getItem('focus-theme');
                        var prefersDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
                        var theme = saved === 'dark' || (!saved && prefersDark) ? 'dark' : 'light';
                        document.documentElement.setAttribute('data-theme', theme);
                      } catch (e) {}
                    })();
                  </script>
                  <style>
                    /* Light theme */
                    :root {
                      --error-illustration-bg: #fceef1;
                      --error-illustration-accent: #fadde4;
                      --error-surface: #ffffff;
                      --rate-limit-backdrop: rgba(15, 23, 42, 0.48);
                      --rate-limit-title: #dc2626;
                      --rate-limit-text: #64748b;
                      --rate-limit-strong: #475569;
                      --rate-limit-close-bg: #f1f5f9;
                      --rate-limit-close-hover: #e2e8f0;
                      --rate-limit-close-color: #334155;
                      --rate-limit-btn-bg: #1663eb;
                      --rate-limit-btn-hover: #1d4ed8;
                    }
                    /* Dark theme */
                    [data-theme="dark"] {
                      --error-illustration-bg: #2c1d26;
                      --error-illustration-accent: #3d222c;
                      --error-surface: #18181b;
                      --rate-limit-backdrop: rgba(2, 6, 23, 0.72);
                      --rate-limit-title: #f87171;
                      --rate-limit-text: #94a3b8;
                      --rate-limit-strong: #e2e8f0;
                      --rate-limit-close-bg: #27272a;
                      --rate-limit-close-hover: #3f3f46;
                      --rate-limit-close-color: #e4e4e7;
                      --rate-limit-btn-bg: #2563eb;
                      --rate-limit-btn-hover: #1d4ed8;
                    }
                    *, *::before, *::after { box-sizing: border-box; }
                    body {
                      font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
                      margin: 0;
                      min-height: 100vh;
                      display: flex;
                      align-items: center;
                      justify-content: center;
                      padding: 1.5rem;
                      background: var(--rate-limit-backdrop);
                      backdrop-filter: blur(3px);
                      -webkit-font-smoothing: antialiased;
                    }
                    .rate-limit-popup {
                      position: relative;
                      width: 100%%;
                      max-width: 520px;
                      background: var(--error-surface);
                      border-radius: 20px;
                      padding: 2.5rem 2.25rem 2.25rem;
                      text-align: center;
                      box-shadow: 0 24px 60px rgba(15, 23, 42, 0.24);
                    }
                    .rate-limit-close {
                      position: absolute;
                      top: 18px;
                      right: 18px;
                      width: 34px;
                      height: 34px;
                      border: 0;
                      border-radius: 10px;
                      background: var(--rate-limit-close-bg);
                      color: var(--rate-limit-close-color);
                      display: inline-flex;
                      align-items: center;
                      justify-content: center;
                      cursor: pointer;
                      transition: background-color 150ms ease;
                    }
                    .rate-limit-close:hover {
                      background: var(--rate-limit-close-hover);
                    }
                    /* Illustration sizing */
                    .rate-limit-illustration {
                      width: 260px;
                      max-width: 100%%;
                      height: auto;
                      display: block;
                      margin: 0 auto 20px;
                    }
                    .rate-limit-title {
                      margin: 0 0 0.65rem;
                      color: var(--rate-limit-title);
                      font-size: 1.5rem;
                      font-weight: 700;
                      letter-spacing: -0.02em;
                      line-height: 1.25;
                    }
                    .rate-limit-message {
                      margin: 0 auto 1.6rem;
                      max-width: 390px;
                      color: var(--rate-limit-text);
                      font-size: 0.95rem;
                      line-height: 1.55;
                    }
                    .rate-limit-message strong {
                      color: var(--rate-limit-strong);
                      font-weight: 700;
                    }
                    .rate-limit-btn {
                      display: inline-flex;
                      align-items: center;
                      justify-content: center;
                      gap: 0.5rem;
                      padding: 0.72rem 1.45rem;
                      background: var(--rate-limit-btn-bg);
                      color: #ffffff;
                      border-radius: 10px;
                      text-decoration: none;
                      font-size: 0.9375rem;
                      font-weight: 600;
                      transition: background-color 150ms ease;
                    }
                    .rate-limit-btn:hover {
                      background: var(--rate-limit-btn-hover);
                    }
                  </style>
                </head>
                <body>
                  <div class="rate-limit-popup" role="alertdialog" aria-modal="true" aria-labelledby="rateLimitTitle" aria-describedby="rateLimitMessage">
                    <button type="button" class="rate-limit-close" aria-label="Close" onclick="if(window.history.length>1){window.history.back();}else{window.location.href='/dashboard';}">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M18 6 6 18"/><path d="m6 6 12 12"/>
                      </svg>
                    </button>
                    <svg xmlns="http://www.w3.org/2000/svg"
                         class="rate-limit-illustration"
                         width="320"
                         height="180"
                         viewBox="0 0 320 180"
                         fill="none"
                         role="img"
                         aria-label="Too many requests">
                      <defs>
                        <linearGradient id="serverGradient" x1="0" y1="0" x2="1" y2="1">
                          <stop offset="0%%" stop-color="#A8BFF0"/>
                          <stop offset="100%%" stop-color="#6689D1"/>
                        </linearGradient>
                        <linearGradient id="warningGradient" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="0%%" stop-color="#FF6868"/>
                          <stop offset="100%%" stop-color="#E53935"/>
                        </linearGradient>
                        <g id="serverUnit">
                          <rect width="124" height="36" rx="7" fill="#5276BD"/>
                          <rect x="4" y="4" width="116" height="28" rx="4" fill="url(#serverGradient)"/>
                          <path d="M8 4H112L70 32H8Z" fill="#FFFFFF" opacity=".13"/>
                          <circle cx="18" cy="18" r="4.5" fill="#637FAE"/>
                          <circle cx="33" cy="18" r="3.5" fill="#86C5AF"/>
                          <g fill="#496CAC">
                            <circle cx="82" cy="18" r="3.5"/>
                            <circle cx="95" cy="18" r="3.5"/>
                            <circle cx="108" cy="18" r="3.5"/>
                          </g>
                        </g>
                      </defs>
                      <path d="M53 155 C12 155 8 91 53 79 C55 30 109 13 150 42 C194 8 245 39 254 79 C311 74 328 151 275 155Z"
                            fill="var(--error-illustration-bg, #FCEEF1)"/>
                      <path d="M63 155 C35 155 40 117 68 116 C79 98 102 104 113 124 H257 C287 124 291 155 266 155Z"
                            fill="var(--error-illustration-accent, #FADDE4)"
                            opacity=".65"/>
                      <use href="#serverUnit" x="99" y="37"/>
                      <use href="#serverUnit" x="99" y="80"/>
                      <use href="#serverUnit" x="99" y="123"/>
                      <path d="M211 101 Q219 88 227 101 L257 148 Q264 160 250 160 H188 Q174 160 181 148Z"
                            fill="url(#warningGradient)"
                            stroke="var(--error-surface, #FFFFFF)"
                            stroke-width="4"
                            stroke-linejoin="round"/>
                      <path d="M211 104 Q218 93 224 104 L237 126 L190 151Z"
                            fill="#FFFFFF"
                            opacity=".12"/>
                      <path d="M219 118V135" stroke="#FFFFFF" stroke-width="7" stroke-linecap="round"/>
                      <circle cx="219" cy="146" r="4" fill="#FFFFFF"/>
                      <g stroke="#EF4444" stroke-width="5" stroke-linecap="round">
                        <path d="M223 5V17"/>
                        <path d="M247 12L237 22"/>
                        <path d="M242 34H256"/>
                      </g>
                    </svg>
                    <h1 class="rate-limit-title" id="rateLimitTitle">429 · Too Many Requests</h1>
                    <p class="rate-limit-message" id="rateLimitMessage">
                      Rate limit exceeded for <strong>%s</strong>. Please wait <span id="rateLimitWait">%d %s</span> before trying again.
                    </p>
                    <a class="rate-limit-btn" href="/dashboard">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <polyline points="9 14 4 9 9 4"/>
                        <path d="M20 20v-7a4 4 0 0 0-4-4H4"/>
                      </svg>
                      <span>Return to Dashboard</span>
                    </a>
                  </div>
                  <script>
                    (function() {
                      var remaining = %d;
                      var waitEl = document.getElementById('rateLimitWait');
                      var msgEl = document.getElementById('rateLimitMessage');
                      if (!waitEl || !msgEl || remaining <= 0) return;
                      var timer = setInterval(function() {
                        remaining -= 1;
                        if (remaining <= 0) {
                          clearInterval(timer);
                          msgEl.innerHTML = 'Rate limit exceeded for <strong>%s</strong>. You can try again now.';
                          return;
                        }
                        waitEl.textContent = remaining + (remaining === 1 ? ' second' : ' seconds');
                      }, 1000);
                    })();
                  </script>
                </body>
                </html>
                """.formatted(safeDescription, resetSeconds, waitUnit, resetSeconds, safeDescription);
    }

    private String escapeHtml(String value) {
        if (value == null) return "";
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private String escapeJson(String value) {
        if (value == null) return "";
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }
}
