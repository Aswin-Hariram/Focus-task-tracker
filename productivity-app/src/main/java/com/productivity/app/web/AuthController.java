package com.productivity.app.web;

import com.productivity.app.security.JwtService;
import com.productivity.app.security.WorkspaceAccess;
import com.productivity.app.service.Accounts;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AuthController {
    private final Accounts accounts;
    private final JwtService jwtService;

    public AuthController(Accounts accounts, JwtService jwtService) {
        this.accounts = accounts;
        this.jwtService = jwtService;
    }

    @GetMapping("/login")
    public String login(Model model) {
        model.addAttribute("register", false);
        return "auth";
    }

    @GetMapping("/register")
    public String register(Model model) {
        model.addAttribute("register", true);
        return "auth";
    }

    @PostMapping("/register")
    public String create(@RequestParam String fullName, @RequestParam String email, @RequestParam String password,
                         @RequestParam String confirmPassword, HttpServletRequest request,
                         HttpServletResponse response, Model model) {
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        model.addAttribute("email", email);
        model.addAttribute("fullName", fullName);
        String error;
        if (fullName.isBlank() || fullName.strip().length() > 120) error = "Enter your full name (up to 120 characters).";
        else if (normalized.length() > 254 || !normalized.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) error = "Enter a valid email address.";
        else if (password.length() < 8 || password.length() > 256 || password.chars().noneMatch(c -> c >= 'A' && c <= 'Z')
                || password.chars().noneMatch(c -> c >= '0' && c <= '9')) error = "Use 8–256 characters, including an uppercase letter and a number.";
        else if (!password.equals(confirmPassword)) error = "The passwords must match.";
        else {
            try {
                String cleanName = fullName.strip();
                return startSession(accounts.create(cleanName, normalized, password), cleanName, request, response);
            } catch (DuplicateKeyException ex) {
                error = "This email is already registered. Sign in to continue.";
            }
        }
        model.addAttribute("authError", error);
        return register(model);
    }

    @PostMapping("/login")
    public String signIn(@RequestParam String email, @RequestParam String password,
                         HttpServletRequest request, HttpServletResponse response, Model model) {
        UUID id = password.length() > 256 ? null : accounts.authenticate(email.strip().toLowerCase(Locale.ROOT), password);
        if (id != null) return startSession(id, accounts.fullName(id), request, response);
        model.addAttribute("email", email);
        model.addAttribute("authError", "The email or password is incorrect.");
        return login(model);
    }

    private String startSession(UUID id, String fullName, HttpServletRequest request, HttpServletResponse response) {
        accounts.prepare(id);
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        String token = jwtService.issue(id, fullName);
        WorkspaceAccess.writeJwtCookie(request, response, token, jwtService.getExpirationSeconds(), jwtService.isCookieSecure());
        return "redirect:/";
    }

    @PostMapping("/logout")
    public String logout(HttpServletRequest request, HttpServletResponse response) {
        jwtService.revoke(WorkspaceAccess.resolveToken(request));
        WorkspaceAccess.clearJwtCookie(request, response, jwtService.isCookieSecure());
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        return "redirect:/login";
    }
}
