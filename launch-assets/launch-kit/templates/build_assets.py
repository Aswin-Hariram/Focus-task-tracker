#!/usr/bin/env python3
"""
Generate authentic Focus v1.0.0 launch posters & social carousel images
using REAL Focus screenshots, logo, platform logos, and brand palette.
"""
from pathlib import Path
import subprocess
import sys

SCRIPT_DIR = Path(__file__).resolve().parent
KIT_DIR = SCRIPT_DIR.parent
REPO_ROOT = KIT_DIR.parent.parent
FEATURES_DIR = REPO_ROOT / "download-site" / "public" / "features"
CAROUSEL_DIR = KIT_DIR / "carousel"
CAROUSEL_DIR.mkdir(parents=True, exist_ok=True)

CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

# Official Focus logo SVG (from download-site/public/focus-logo.svg)
FOCUS_LOGO = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="100%" height="100%">
  <rect width="256" height="256" rx="58" fill="#182650"/>
  <rect x="4" y="4" width="248" height="248" rx="54" fill="none" stroke="#8BA9FF" stroke-opacity=".55" stroke-width="8"/>
  <path fill="#8BA9FF" d="M32 108V72a40 40 0 0 1 40-40h36v32H72a8 8 0 0 0-8 8v36Z"/>
  <path fill="#50E2D0" d="M224 148v36a40 40 0 0 1-40 40h-36v-32h36a8 8 0 0 0 8-8v-36Z"/>
  <path fill="#FFD58A" d="M123.8 88.2a6 6 0 0 1 8.4 0l35.6 35.6a6 6 0 0 1 0 8.4l-35.6 35.6a6 6 0 0 1-8.4 0l-35.6-35.6a6 6 0 0 1 0-8.4Z"/>
</svg>"""

# Platform logos (from download-site/src/components/PlatformLogos.jsx)
MACOS_LOGO = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="100%" height="100%">
  <defs>
    <linearGradient id="mac-bg" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0%" stop-color="#00cfff"/>
      <stop offset="100%" stop-color="#0095ff"/>
    </linearGradient>
    <linearGradient id="mac-face" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0%" stop-color="#ffffff"/>
      <stop offset="100%" stop-color="#e5f5ff"/>
    </linearGradient>
  </defs>
  <rect width="64" height="64" rx="15" ry="15" fill="url(#mac-bg)"/>
  <path d="M40 5C34.5 5 31 10 29 19c-1.4 6.2-2.4 12.2-2.8 14.3-.2 1 .4 1.7 1.4 1.7h5.2c0 8 .4 16 4 21 2.2 3 5.2 3 8.2 3h2c7 0 11.5-5.5 11.5-15V19C58.5 10 52 5 44 5h-4z" fill="url(#mac-face)"/>
  <rect x="16.8" y="18.8" width="3.8" height="7.4" rx="1.9" fill="#06080b"/>
  <rect x="43.4" y="18.8" width="3.8" height="7.4" rx="1.9" fill="#06080b"/>
  <path d="M14.5 42.8C22 51.2 42 51.2 49.5 42.8" fill="none" stroke="#06080b" stroke-width="3.2" stroke-linecap="round"/>
</svg>"""

WINDOWS_LOGO = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="100%" height="100%">
  <path fill="#0078D4" d="M2 2h9.5v9.5H2zM12.5 2H22v9.5h-9.5zM2 12.5h9.5V22H2zM12.5 12.5H22V22h-9.5z"/>
</svg>"""

LINUX_LOGO = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="100%" height="100%">
  <ellipse cx="20" cy="56" rx="10" ry="5" fill="#f5a623" stroke="#d07c00" stroke-width="1.5"/>
  <ellipse cx="44" cy="56" rx="10" ry="5" fill="#f5a623" stroke="#d07c00" stroke-width="1.5"/>
  <path d="M32 6c-8.5 0-13.5 6.8-13.5 15.2 0 4.5-1.2 6.8-3.8 11.2C11.4 38 9 43.2 9.5 48.2c.5 5.2 5.4 8.3 13 8.8h19c7.6-.5 12.5-3.6 13-8.8.5-5-1.9-10.2-5.2-15.8-2.6-4.4-3.8-6.7-3.8-11.2C45.5 12.8 40.5 6 32 6z" fill="#1e1e1e"/>
  <path d="M16.5 29.5c-4.8 4.4-8.2 10.6-7.6 14.8.4 2.5 2.4 3 4.2 1.2 2.4-2.4 4.2-7.5 4.8-11.8z" fill="#2d2d2d"/>
  <path d="M47.5 29.5c4.8 4.4 8.2 10.6 7.6 14.8-.4 2.5-2.4 3-4.2 1.2-2.4-2.4-4.2-7.5-4.8-11.8z" fill="#2d2d2d"/>
  <ellipse cx="32" cy="40.5" rx="13.5" ry="14" fill="#fafafa"/>
  <path d="M21.5 46c2.5 4.8 6.4 7.6 10.5 7.6s8-2.8 10.5-7.6c-2.8 2.6-6.5 4.1-10.5 4.1s-7.7-1.5-10.5-4.1z" fill="#e6e6e6"/>
  <ellipse cx="26.2" cy="18.2" rx="4.2" ry="5.1" fill="#ffffff"/>
  <ellipse cx="37.8" cy="18.2" rx="4.2" ry="5.1" fill="#ffffff"/>
  <ellipse cx="27.2" cy="18.8" rx="2.1" ry="2.6" fill="#111111"/>
  <ellipse cx="36.8" cy="18.8" rx="2.1" ry="2.6" fill="#111111"/>
  <circle cx="27.9" cy="17.8" r="0.8" fill="#ffffff"/>
  <circle cx="37.5" cy="17.8" r="0.8" fill="#ffffff"/>
  <path d="M23.5 24.4c0-2.6 4.2-4.2 8.5-4.2s8.5 1.6 8.5 4.2c0 2.8-5.1 6-8.5 6s-8.5-3.2-8.5-6z" fill="#f7a600" stroke="#cf7a00" stroke-width="1.2"/>
  <path d="M25.5 25c2.2 1.2 4.3 1.7 6.5 1.7s4.3-.5 6.5-1.7" fill="none" stroke="#c87000" stroke-width="1"/>
  <path d="M11 56.5c-.4-2.5 2.4-4.8 6.5-4.8 4.4 0 8.5 2.3 8.8 5.2.2 2-2.2 3.1-7.8 3.1-4.8 0-7.1-1.3-7.5-3.5z" fill="#f7a600" stroke="#cf7a00" stroke-width="1.3"/>
  <path d="M53 56.5c.4-2.5-2.4-4.8-6.5-4.8-4.4 0-8.5 2.3-8.8 5.2-.2 2 2.2 3.1 7.8 3.1 4.8 0 7.1-1.3 7.5-3.5z" fill="#f7a600" stroke="#cf7a00" stroke-width="1.3"/>
</svg>"""


def img_uri(filename: str) -> str:
    override = SCRIPT_DIR / filename
    path = override if override.exists() else (FEATURES_DIR / filename)
    if not path.exists():
        raise FileNotFoundError(f"Missing screenshot: {path}")
    return path.as_uri()


def icon_svg(name: str, color: str = "currentColor", size: int = 18) -> str:
    paths = {
        "kanban": '<rect x="3" y="4" width="5" height="16" rx="1.5"/><rect x="10" y="4" width="5" height="10" rx="1.5"/><rect x="17" y="4" width="4" height="13" rx="1.5"/>',
        "shield": '<path d="M12 3l7 3v5c0 5-3.2 8.7-7 10-3.8-1.3-7-5-7-10V6l7-3z"/><path d="M9.5 12.2l1.8 1.8 3.5-3.6"/>',
        "calendar": '<rect x="3" y="5" width="18" height="16" rx="2"/><path d="M8 3v4M16 3v4M3 10h18"/>',
        "chart": '<path d="M4 19h16"/><path d="M7 15v-4M12 15V7M17 15v-6"/>',
        "download": '<path d="M12 4v11"/><path d="M7.5 11.5L12 16l4.5-4.5"/><path d="M4 19h16"/>',
        "lock": '<rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
        "clock": '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
        "book": '<path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H19v16H6.5A2.5 2.5 0 0 0 4 21.5z"/><path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H19"/>',
        "database": '<ellipse cx="12" cy="6" rx="7" ry="3"/><path d="M5 6v6c0 1.7 3.1 3 7 3s7-1.3 7-3V6"/><path d="M5 12v6c0 1.7 3.1 3 7 3s7-1.3 7-3v-6"/>',
        "check": '<path d="M5 12.5l4.2 4.2L19 7"/>',
        "arrow": '<path d="M5 12h14"/><path d="M13 6l6 6-6 6"/>',
    }
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 24 24" fill="none" stroke="{color}" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round">{paths[name]}</svg>'


BASE_CSS = """
* { box-sizing: border-box; margin: 0; padding: 0; }
html, body {
  width: var(--w);
  height: var(--h);
  overflow: hidden;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "Helvetica Neue", system-ui, sans-serif;
  -webkit-font-smoothing: antialiased;
  text-rendering: geometricPrecision;
}
.canvas {
  position: relative;
  width: var(--w);
  height: var(--h);
  overflow: hidden;
}
.dark-bg {
  background:
    radial-gradient(ellipse 85% 60% at 88% 12%, rgba(37, 99, 235, 0.42) 0%, rgba(37, 99, 235, 0) 65%),
    radial-gradient(ellipse 65% 55% at 12% 88%, rgba(79, 70, 229, 0.34) 0%, rgba(79, 70, 229, 0) 65%),
    radial-gradient(ellipse 45% 45% at 62% 72%, rgba(80, 226, 208, 0.14) 0%, rgba(80, 226, 208, 0) 65%),
    linear-gradient(140deg, #070F21 0%, #0E1B3B 48%, #14265E 100%);
  color: #F8FAFF;
}
.light-bg {
  background:
    radial-gradient(ellipse 70% 55% at 12% 8%, rgba(37, 99, 235, 0.10) 0%, rgba(37, 99, 235, 0) 65%),
    radial-gradient(ellipse 60% 55% at 92% 92%, rgba(80, 226, 208, 0.12) 0%, rgba(80, 226, 208, 0) 65%),
    linear-gradient(180deg, #FFFFFF 0%, #F4F7FE 100%);
  color: #0F172A;
}
.grid-overlay {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(to right, rgba(255,255,255,0.032) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(255,255,255,0.032) 1px, transparent 1px);
  background-size: 48px 48px;
}
.grid-overlay-light {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(to right, rgba(15,23,42,0.035) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(15,23,42,0.035) 1px, transparent 1px);
  background-size: 48px 48px;
}
.win {
  border-radius: 16px;
  overflow: hidden;
  background: #FFFFFF;
  border: 1px solid rgba(148, 163, 184, 0.35);
  box-shadow:
    0 32px 72px rgba(4, 9, 24, 0.55),
    0 12px 24px rgba(4, 9, 24, 0.35),
    0 0 0 1px rgba(255, 255, 255, 0.08);
}
.win-light {
  border-radius: 14px;
  overflow: hidden;
  background: #FFFFFF;
  border: 1px solid #CBD5E1;
  box-shadow:
    0 22px 50px rgba(15, 23, 42, 0.12),
    0 4px 12px rgba(15, 23, 42, 0.06);
}
.win-bar {
  height: 28px;
  padding: 0 12px;
  display: flex;
  align-items: center;
  gap: 6px;
  background: #F1F5F9;
  border-bottom: 1px solid #E2E8F0;
}
.win-bar-sm {
  height: 22px;
  padding: 0 9px;
  gap: 5px;
}
.dot { width: 9px; height: 9px; border-radius: 50%; }
.dot-sm { width: 7px; height: 7px; }
.dot-r { background: #FF5F57; }
.dot-y { background: #FEBC2E; }
.dot-g { background: #28C840; }
.win-url {
  margin-left: 10px;
  padding: 2px 10px;
  border-radius: 999px;
  background: #FFFFFF;
  border: 1px solid #E2E8F0;
  color: #64748B;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.01em;
}
.win img, .win-light img {
  display: block;
  width: 100%;
  height: auto;
}
.logo-box {
  flex: none;
  border-radius: 22%;
  overflow: hidden;
  box-shadow: 0 12px 30px rgba(7, 15, 33, 0.45);
}
.logo-box-light {
  flex: none;
  border-radius: 22%;
  overflow: hidden;
  box-shadow: 0 8px 20px rgba(24, 38, 80, 0.22);
}
.wave-svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
}
"""


def window_html(img_file: str, url: str = "localhost:8484", light: bool = False, compact: bool = False, extra_style: str = "") -> str:
    cls = "win-light" if light else "win"
    bar_cls = "win-bar win-bar-sm" if compact else "win-bar"
    dot_cls = "dot dot-sm" if compact else "dot"
    url_html = f'<span class="win-url">{url}</span>' if url and not compact else ""
    return f"""
    <div class="{cls}" style="{extra_style}">
      <div class="{bar_cls}">
        <span class="{dot_cls} dot-r"></span>
        <span class="{dot_cls} dot-y"></span>
        <span class="{dot_cls} dot-g"></span>
        {url_html}
      </div>
      <img src="{img_uri(img_file)}" alt=""/>
    </div>"""


def wrap_doc(w: int, h: int, body: str, extra_css: str = "") -> str:
    return f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<style>
:root {{ --w: {w}px; --h: {h}px; }}
{BASE_CSS}
{extra_css}
</style>
</head>
<body>{body}</body>
</html>"""


def page_01_launch_poster():
    """1080 x 1350 — Portrait launch poster (Instagram / LinkedIn / Threads)."""
    body = f"""
    <div class="canvas dark-bg">
      <div class="grid-overlay"></div>
      <svg class="wave-svg" viewBox="0 0 1080 1350" preserveAspectRatio="none">
        <defs>
          <linearGradient id="bw" x1="0%" y1="100%" x2="100%" y2="0%">
            <stop offset="0%" stop-color="#1E3A8A" stop-opacity="0"/>
            <stop offset="55%" stop-color="#2563EB" stop-opacity="0.28"/>
            <stop offset="100%" stop-color="#50E2D0" stop-opacity="0.16"/>
          </linearGradient>
        </defs>
        <path d="M-40 940 C260 760 520 860 780 680 S1040 520 1120 460 L1120 1380 H-40Z" fill="url(#bw)"/>
        <path d="M-40 940 C260 760 520 860 780 680 S1040 520 1120 460" fill="none" stroke="#60A5FA" stroke-opacity="0.28" stroke-width="2"/>
      </svg>

      <!-- Top Header -->
      <div style="position:relative; z-index:2; padding: 62px 64px 0; text-align:center;">
        <div style="display:inline-flex; align-items:center; gap:14px; margin-bottom:26px;">
          <div class="logo-box" style="width:58px; height:58px;">{FOCUS_LOGO}</div>
          <span style="font-size:34px; font-weight:800; letter-spacing:-0.04em; color:#FFFFFF;">Focus</span>
          <span style="padding:6px 13px; border-radius:999px; background:rgba(139,169,255,0.16); border:1px solid rgba(139,169,255,0.38); color:#DCE8FF; font-size:15px; font-weight:700; letter-spacing:0.02em;">v1.0.0 LIVE</span>
        </div>

        <h1 style="font-size:74px; line-height:1.02; font-weight:800; letter-spacing:-0.045em; color:#FFFFFF; margin-bottom:20px;">
          Plan your day.<br/>
          <span style="background:linear-gradient(90deg, #8BA9FF 0%, #50E2D0 55%, #FFD58A 100%); -webkit-background-clip:text; -webkit-text-fill-color:transparent;">Own your data.</span>
        </h1>

        <p style="font-size:23px; line-height:1.48; color:#CBD8F5; max-width:780px; margin:0 auto; font-weight:450;">
          A local-first desktop workspace for tasks, daily Kanban, timers,<br/>runbooks, an encrypted vault, and productivity analytics.
        </p>
      </div>

      <!-- Real Product Screenshots Stack -->
      <div style="position:relative; z-index:3; height:662px; margin-top:32px;">
        <!-- Main center Dashboard (new 2000x1050 100% quality screenshot) -->
        <div style="position:absolute; left:64px; top:18px; width:952px; z-index:2;">
          {window_html("dashboard-new.jpg", "localhost:8484/dashboard")}
        </div>
        <!-- Bottom-left overlapping Analytics -->
        <div style="position:absolute; left:40px; top:416px; width:398px; z-index:4; transform: rotate(-1.3deg);">
          {window_html("analytics-demo.jpg", "Analytics", compact=True)}
        </div>
        <!-- Bottom-right overlapping Daily Board -->
        <div style="position:absolute; right:40px; top:384px; width:434px; z-index:5; transform: rotate(1.1deg);">
          {window_html("board-demo.jpg", "Daily board", compact=True)}
        </div>
        <!-- Floating label chip cleanly above top-right corner -->
        <div style="position:absolute; right:64px; top:-4px; z-index:6; display:inline-flex; align-items:center; gap:9px; padding:10px 16px; border-radius:999px; background:#0E1B3B; border:1px solid rgba(80,226,208,0.6); box-shadow:0 12px 30px rgba(4,9,24,0.5); color:#50E2D0; font-size:15px; font-weight:700;">
          {icon_svg("lock", "#50E2D0", 16)}
          <span>AES-256-GCM Local Vault</span>
        </div>
      </div>

      <!-- 4 Real Feature Pills -->
      <div style="position:relative; z-index:4; display:flex; justify-content:center; gap:14px; padding:0 48px; margin-top:26px;">
        <div style="display:flex; align-items:center; gap:8px; padding:11px 16px; border-radius:12px; background:rgba(255,255,255,0.07); border:1px solid rgba(255,255,255,0.14); font-size:15px; font-weight:650; color:#EFF4FF;">
          {icon_svg("kanban", "#8BA9FF", 17)} Kanban &amp; Timers
        </div>
        <div style="display:flex; align-items:center; gap:8px; padding:11px 16px; border-radius:12px; background:rgba(255,255,255,0.07); border:1px solid rgba(255,255,255,0.14); font-size:15px; font-weight:650; color:#EFF4FF;">
          {icon_svg("book", "#50E2D0", 17)} Remember &amp; Vault
        </div>
        <div style="display:flex; align-items:center; gap:8px; padding:11px 16px; border-radius:12px; background:rgba(255,255,255,0.07); border:1px solid rgba(255,255,255,0.14); font-size:15px; font-weight:650; color:#EFF4FF;">
          {icon_svg("calendar", "#FFD58A", 17)} Leave &amp; Work Log
        </div>
        <div style="display:flex; align-items:center; gap:8px; padding:11px 16px; border-radius:12px; background:rgba(255,255,255,0.07); border:1px solid rgba(255,255,255,0.14); font-size:15px; font-weight:650; color:#EFF4FF;">
          {icon_svg("chart", "#93C5FD", 17)} Analytics
        </div>
      </div>

      <!-- Bottom Dock -->
      <div style="position:absolute; left:0; right:0; bottom:0; z-index:10; height:128px; padding:0 58px 18px; display:flex; align-items:center; justify-content:space-between; background:rgba(7,14,32,0.92); border-top:1px solid rgba(148,163,184,0.2);">
        <div>
          <div style="display:flex; align-items:center; gap:12px; margin-bottom:7px;">
            <span style="width:24px; height:24px; display:inline-block;">{MACOS_LOGO}</span>
            <span style="width:21px; height:21px; display:inline-block;">{WINDOWS_LOGO}</span>
            <span style="width:23px; height:23px; display:inline-block;">{LINUX_LOGO}</span>
            <span style="font-size:17px; font-weight:700; color:#FFFFFF; margin-left:4px;">macOS · Windows · Linux</span>
          </div>
          <div style="font-size:14.5px; color:#94A3B8; font-weight:500; white-space:nowrap;">Free to Use · All-in-One Suite · 100% On-Device</div>
        </div>
        <div style="display:inline-flex; align-items:center; gap:10px; padding:17px 28px; border-radius:14px; background:linear-gradient(135deg, #2563EB 0%, #1D4ED8 100%); box-shadow:0 12px 28px rgba(37,99,235,0.45); color:#FFFFFF; font-size:21px; font-weight:800; letter-spacing:-0.01em;">
          {icon_svg("download", "#FFFFFF", 21)}
          <span>focus-download.vercel.app</span>
        </div>
      </div>
    </div>"""
    return wrap_doc(1080, 1350, body)


def page_02_hero_banner():
    """1600 x 900 — 16:9 Launch Hero Banner (X / LinkedIn / README / Discord)."""
    body = f"""
    <div class="canvas dark-bg">
      <div class="grid-overlay"></div>
      <svg class="wave-svg" viewBox="0 0 1600 900" preserveAspectRatio="none">
        <defs>
          <linearGradient id="bw2" x1="0%" y1="100%" x2="100%" y2="0%">
            <stop offset="0%" stop-color="#1E3A8A" stop-opacity="0"/>
            <stop offset="50%" stop-color="#2563EB" stop-opacity="0.35"/>
            <stop offset="100%" stop-color="#38BDF8" stop-opacity="0.22"/>
          </linearGradient>
          <linearGradient id="pw2" x1="0%" y1="100%" x2="100%" y2="0%">
            <stop offset="0%" stop-color="#312E81" stop-opacity="0.1"/>
            <stop offset="100%" stop-color="#8B5CF6" stop-opacity="0.28"/>
          </linearGradient>
        </defs>
        <path d="M-80 760 C240 940 520 760 880 500 S1360 120 1680 60 L1680 960 H-80Z" fill="url(#pw2)"/>
        <path d="M-80 860 C280 940 580 680 960 440 S1380 220 1680 120 L1680 340 C1380 420 1080 560 760 760 S280 980 -80 920Z" fill="url(#bw2)"/>
      </svg>

      <!-- Left Content -->
      <div style="position:relative; z-index:4; width:640px; height:100%; padding:82px 0 72px 84px; display:flex; flex-direction:column; justify-content:center;">
        <div style="display:inline-flex; align-items:center; gap:9px; width:fit-content; padding:8px 16px; border-radius:999px; background:rgba(37,99,235,0.22); border:1px solid rgba(139,169,255,0.42); font-size:14px; font-weight:750; letter-spacing:0.06em; color:#DCE8FF; margin-bottom:28px;">
          <span style="width:8px; height:8px; border-radius:50%; background:#50E2D0;"></span>
          <span>RELEASE v1.0.0 · FREE DESKTOP APP</span>
        </div>

        <div style="display:flex; align-items:center; gap:18px; margin-bottom:24px;">
          <div class="logo-box" style="width:68px; height:68px;">{FOCUS_LOGO}</div>
          <span style="font-size:46px; font-weight:800; letter-spacing:-0.045em; color:#FFFFFF;">Focus</span>
        </div>

        <h1 style="font-size:66px; line-height:1.03; font-weight:800; letter-spacing:-0.045em; color:#FFFFFF; margin-bottom:22px;">
          Your workspace,<br/>
          <span style="background:linear-gradient(90deg, #8BA9FF 0%, #50E2D0 100%); -webkit-background-clip:text; -webkit-text-fill-color:transparent;">running locally.</span>
        </h1>

        <p style="font-size:21px; line-height:1.52; color:#CBD8F5; max-width:540px; margin-bottom:36px;">
          Daily Kanban board, active task timers, knowledge base, AES-256-GCM vault, leave tracking &amp; analytics — 100% on your machine.
        </p>

        <div style="display:flex; align-items:center; gap:16px; margin-bottom:28px;">
          <div style="display:inline-flex; align-items:center; gap:11px; padding:18px 28px; border-radius:14px; background:linear-gradient(135deg, #2563EB 0%, #1D4ED8 100%); box-shadow:0 14px 32px rgba(37,99,235,0.48); color:#FFFFFF; font-size:21px; font-weight:800;">
            {icon_svg("download", "#FFFFFF", 22)}
            <span>focus-download.vercel.app</span>
          </div>
        </div>

        <div style="display:flex; align-items:center; gap:20px; color:#DCE8FF; font-size:15px; font-weight:650;">
          <span style="display:inline-flex; align-items:center; gap:8px;">
            <span style="width:20px; height:20px; display:inline-block;">{MACOS_LOGO}</span> macOS DMG
          </span>
          <span style="display:inline-flex; align-items:center; gap:8px;">
            <span style="width:18px; height:18px; display:inline-block;">{WINDOWS_LOGO}</span> Windows EXE
          </span>
          <span style="display:inline-flex; align-items:center; gap:8px;">
            <span style="width:20px; height:20px; display:inline-block;">{LINUX_LOGO}</span> Linux ZIP
          </span>
        </div>
      </div>

      <!-- Right Real Screenshots Showcase -->
      <div style="position:absolute; right:-24px; top:0; bottom:0; width:960px; z-index:3;">
        <!-- Rear Daily Board -->
        <div style="position:absolute; right:44px; top:56px; width:640px; transform:rotate(2.2deg); opacity:0.96;">
          {window_html("board-demo.jpg", "Daily board", compact=True)}
        </div>
        <!-- Front Dashboard -->
        <div style="position:absolute; left:10px; top:286px; width:790px; transform:rotate(-1.1deg); z-index:3;">
          {window_html("dashboard-new.jpg", "localhost:8484/dashboard")}
        </div>
        <!-- Small Vault Locked Badge -->
        <div style="position:absolute; right:72px; bottom:58px; z-index:5; display:inline-flex; align-items:center; gap:10px; padding:12px 18px; border-radius:14px; background:rgba(10,20,46,0.95); border:1px solid rgba(80,226,208,0.5); box-shadow:0 16px 36px rgba(4,9,24,0.5);">
          <div style="width:36px; height:36px; border-radius:10px; background:rgba(80,226,208,0.16); display:grid; place-items:center;">
            {icon_svg("lock", "#50E2D0", 19)}
          </div>
          <div>
            <div style="font-size:14px; font-weight:750; color:#FFFFFF;">Zero-Knowledge Vault</div>
            <div style="font-size:12px; color:#50E2D0; font-weight:600;">AES-256-GCM · Local decrypt</div>
          </div>
        </div>
      </div>
    </div>"""
    return wrap_doc(1600, 900, body)


def page_03_showcase_grid():
    """1200 x 1200 — 1:1 Square Product Feature Bento Grid (Real Screenshots)."""
    cards = [
        ("Daily Board", "Kanban columns, date filters & active timers", "board-demo.jpg", "#2563EB", "#EFF6FF", "kanban"),
        ("Progress Timeline", "Task timer, work sessions, notes & files", "progress-demo.jpg", "#0D9488", "#F0FDFA", "clock"),
        ("Remember & Vault", "Runbooks, checklists & AES-256-GCM vault", "remember-demo.jpg", "#7C3AED", "#F5F3FF", "book"),
        ("Analytics", "Trends, status breakdown & category heatmap", "analytics-demo.jpg", "#D97706", "#FFFBEB", "chart"),
    ]
    card_html = ""
    for title, desc, img, color, bg, ico in cards:
        card_html += f"""
        <div style="background:#FFFFFF; border:1px solid #DCE5F4; border-radius:20px; padding:18px 18px 16px; display:flex; flex-direction:column; gap:13px; box-shadow:0 10px 30px rgba(15,23,42,0.06);">
          <div style="border-radius:12px; overflow:hidden; border:1px solid #E2E8F0; aspect-ratio:1920/1205; background:#F8FAFC;">
            <img src="{img_uri(img)}" alt="" style="width:100%; height:100%; object-fit:cover; object-position:top left; display:block;"/>
          </div>
          <div style="display:flex; align-items:center; gap:12px; padding:0 4px;">
            <div style="width:40px; height:40px; border-radius:11px; background:{bg}; display:grid; place-items:center; flex:none;">
              {icon_svg(ico, color, 20)}
            </div>
            <div>
              <div style="font-size:21px; font-weight:800; color:#0F172A; letter-spacing:-0.025em; line-height:1.15;">{title}</div>
              <div style="font-size:14px; color:#475569; margin-top:2px; font-weight:500;">{desc}</div>
            </div>
          </div>
        </div>"""

    body = f"""
    <div class="canvas light-bg" style="padding:48px 54px 44px; display:flex; flex-direction:column; justify-content:space-between;">
      <div class="grid-overlay-light"></div>

      <!-- Header -->
      <div style="position:relative; z-index:2; text-align:center;">
        <div style="display:inline-flex; align-items:center; gap:12px; margin-bottom:14px;">
          <div class="logo-box-light" style="width:46px; height:46px;">{FOCUS_LOGO}</div>
          <span style="font-size:28px; font-weight:800; letter-spacing:-0.04em; color:#0F172A;">Focus</span>
          <span style="padding:4px 11px; border-radius:999px; background:#E0E7FF; color:#1E40AF; font-size:13px; font-weight:750;">v1.0.0</span>
        </div>
        <h1 style="font-size:50px; line-height:1.05; font-weight:800; letter-spacing:-0.045em; color:#0F172A;">
          Everything in One Local Workspace
        </h1>
        <p style="font-size:19px; color:#475569; margin-top:10px; font-weight:500;">
          Real screenshots. Zero cloud lock-in. Runs privately on your computer.
        </p>
      </div>

      <!-- 2x2 Real Screenshot Bento Grid -->
      <div style="position:relative; z-index:2; display:grid; grid-template-columns:1fr 1fr; gap:20px; margin-top:26px; margin-bottom:24px;">
        {card_html}
      </div>

      <!-- Footer CTA Bar -->
      <div style="position:relative; z-index:2; height:76px; border-radius:18px; background:linear-gradient(135deg, #0E1B3B 0%, #172E80 100%); padding:0 28px; display:flex; align-items:center; justify-content:space-between; box-shadow:0 16px 36px rgba(15,23,42,0.18);">
        <div style="display:flex; align-items:center; gap:14px; color:#E2E8F0; font-size:16px; font-weight:650;">
          <span style="display:inline-flex; align-items:center; gap:6px;"><span style="width:20px; height:20px; display:inline-block;">{MACOS_LOGO}</span> macOS</span>
          <span style="opacity:0.35;">·</span>
          <span style="display:inline-flex; align-items:center; gap:6px;"><span style="width:17px; height:17px; display:inline-block;">{WINDOWS_LOGO}</span> Windows</span>
          <span style="opacity:0.35;">·</span>
          <span style="display:inline-flex; align-items:center; gap:6px;"><span style="width:19px; height:19px; display:inline-block;">{LINUX_LOGO}</span> Linux</span>
          <span style="opacity:0.35;">·</span>
          <span style="color:#50E2D0;">Free to Use</span>
        </div>
        <div style="display:inline-flex; align-items:center; gap:9px; padding:11px 22px; border-radius:11px; background:#2563EB; color:#FFFFFF; font-size:18px; font-weight:800;">
          {icon_svg("download", "#FFFFFF", 18)}
          <span>focus-download.vercel.app</span>
        </div>
      </div>
    </div>"""
    return wrap_doc(1200, 1200, body)


def page_04_cross_platform():
    """1600 x 900 — Cross-platform download showcase."""
    platforms = [
        ("macOS", "DMG installer", "153 MB", "Applications + Menu Bar tray", MACOS_LOGO),
        ("Windows x64", "EXE installer", "145 MB", "Ready-to-run installer + Start menu", WINDOWS_LOGO),
        ("Linux x64", "Portable ZIP", "271 MB", "Run with bash bin/focus run", LINUX_LOGO),
    ]
    p_cards = ""
    for name, dist, size, note, logo in platforms:
        p_cards += f"""
        <div style="background:#FFFFFF; border:1px solid #CBD8F5; border-radius:16px; padding:18px 18px; box-shadow:0 8px 24px rgba(15,23,42,0.05);">
          <div style="display:flex; align-items:center; gap:11px; margin-bottom:10px;">
            <span style="width:30px; height:30px; flex:none; display:inline-block;">{logo}</span>
            <div>
              <div style="font-size:17px; font-weight:800; color:#0F172A; line-height:1.15; white-space:nowrap;">{name}</div>
              <div style="font-size:11.5px; color:#2563EB; font-weight:700; white-space:nowrap; margin-top:2px;">{dist} · {size}</div>
            </div>
          </div>
          <div style="font-size:12.5px; color:#475569; font-weight:500; line-height:1.35;">{note}</div>
        </div>"""

    body = f"""
    <div class="canvas light-bg">
      <div class="grid-overlay-light"></div>

      <!-- Left column -->
      <div style="position:relative; z-index:4; width:760px; height:100%; padding:78px 0 70px 72px; display:flex; flex-direction:column; justify-content:center;">
        <div style="display:inline-flex; align-items:center; gap:13px; margin-bottom:24px;">
          <div class="logo-box-light" style="width:52px; height:52px;">{FOCUS_LOGO}</div>
          <span style="font-size:32px; font-weight:800; letter-spacing:-0.04em; color:#0F172A;">Focus</span>
          <span style="padding:5px 12px; border-radius:999px; background:#E0E7FF; color:#1E40AF; font-size:13.5px; font-weight:750;">v1.0.0 Desktop</span>
        </div>

        <h1 style="font-size:60px; line-height:1.03; font-weight:800; letter-spacing:-0.045em; color:#0F172A; margin-bottom:20px;">
          Built for Focus.<br/>
          <span style="color:#2563EB;">Runs on Your Machine.</span>
        </h1>

        <p style="font-size:20px; line-height:1.5; color:#475569; margin-bottom:28px; max-width:590px;">
          No subscriptions. No cloud lock-in. A complete suite of productivity tools with one-click backup &amp; restore — running right on your computer.
        </p>

        <div style="display:grid; grid-template-columns:repeat(3, 1fr); gap:14px; margin-bottom:32px; max-width:680px;">
          {p_cards}
        </div>

        <div style="display:flex; align-items:center; gap:18px;">
          <div style="display:inline-flex; align-items:center; gap:11px; padding:17px 28px; border-radius:14px; background:linear-gradient(135deg, #2563EB 0%, #1D4ED8 100%); box-shadow:0 12px 28px rgba(37,99,235,0.32); color:#FFFFFF; font-size:20px; font-weight:800;">
            {icon_svg("download", "#FFFFFF", 20)}
            <span>https://focus-download.vercel.app/</span>
          </div>
        </div>

        <div style="display:flex; align-items:center; gap:20px; margin-top:20px; font-size:14px; color:#64748B; font-weight:600;">
          <span style="display:inline-flex; align-items:center; gap:6px;">{icon_svg("check", "#16A34A", 16)} Free to Use</span>
          <span style="display:inline-flex; align-items:center; gap:6px;">{icon_svg("check", "#16A34A", 16)} Offline-ready</span>
          <span style="display:inline-flex; align-items:center; gap:6px;">{icon_svg("check", "#16A34A", 16)} 100% Local Data</span>
        </div>
      </div>

      <!-- Right Laptop Mockup with REAL Dashboard -->
      <div style="position:absolute; right:52px; top:0; bottom:0; width:760px; display:flex; align-items:center; justify-content:center; z-index:3;">
        <!-- Subtle floating Leave & Work preview behind -->
        <div style="position:absolute; right:10px; top:86px; width:430px; transform:rotate(3deg); z-index:1;">
          {window_html("leave-work-demo.jpg", "Leave and Work", light=True, compact=True)}
        </div>
        <!-- MacBook-style frame with real dashboard -->
        <div style="position:relative; z-index:3; width:690px; margin-top:110px; margin-right:34px;">
          <!-- Lid -->
          <div style="background:#0F172A; border-radius:20px 20px 6px 6px; padding:12px 12px 10px; box-shadow:0 30px 65px rgba(15,23,42,0.28); border:1px solid #334155;">
            <div style="width:7px; height:7px; border-radius:50%; background:#334155; margin:0 auto 7px;"></div>
            <div style="border-radius:8px; overflow:hidden; background:#FFFFFF;">
              <img src="{img_uri('dashboard-new.jpg')}" alt="" style="width:100%; display:block;"/>
            </div>
          </div>
          <!-- Base -->
          <div style="height:18px; width:108%; margin-left:-4%; background:linear-gradient(180deg, #E2E8F0 0%, #CBD5E1 65%, #94A3B8 100%); border-radius:2px 2px 14px 14px; position:relative; box-shadow:0 16px 32px rgba(15,23,42,0.18);">
            <div style="width:100px; height:6px; background:#94A3B8; border-radius:0 0 6px 6px; margin:0 auto;"></div>
          </div>
        </div>
      </div>
    </div>"""
    return wrap_doc(1600, 900, body)


def page_05_og_thumbnail():
    """1200 x 630 — Open Graph / Product Hunt / Link preview card."""
    body = f"""
    <div class="canvas dark-bg">
      <div class="grid-overlay"></div>
      <div style="position:relative; z-index:4; width:560px; height:100%; padding:54px 0 54px 62px; display:flex; flex-direction:column; justify-content:space-between;">
        <div style="display:flex; align-items:center; gap:14px;">
          <div class="logo-box" style="width:54px; height:54px;">{FOCUS_LOGO}</div>
          <div>
            <div style="font-size:32px; font-weight:800; letter-spacing:-0.04em; color:#FFFFFF; line-height:1;">Focus</div>
            <div style="font-size:13px; color:#50E2D0; font-weight:700; margin-top:4px; letter-spacing:0.04em;">v1.0.0 · FREE DESKTOP APP</div>
          </div>
        </div>

        <div>
          <h1 style="font-size:50px; line-height:1.05; font-weight:800; letter-spacing:-0.045em; color:#FFFFFF; margin-bottom:16px;">
            Local-first<br/>productivity tracker.
          </h1>
          <p style="font-size:19px; line-height:1.45; color:#CBD8F5;">
            Kanban board, timers, knowledge base, encrypted vault, leave log &amp; analytics — all on your device.
          </p>
        </div>

        <div style="display:flex; align-items:center; gap:14px;">
          <div style="display:inline-flex; align-items:center; gap:9px; padding:13px 22px; border-radius:12px; background:#2563EB; color:#FFFFFF; font-size:17px; font-weight:800; box-shadow:0 10px 26px rgba(37,99,235,0.45);">
            {icon_svg("download", "#FFFFFF", 18)} focus-download.vercel.app
          </div>
        </div>
      </div>

      <div style="position:absolute; right:44px; top:112px; width:596px; z-index:3; transform:rotate(-1deg);">
        {window_html("dashboard-new.jpg", "localhost:8484")}
      </div>
    </div>"""
    return wrap_doc(1200, 630, body)


def carousel_slide(slide_num: int, total: int, badge: str, title: str, subtitle: str, content_html: str, dark: bool = False) -> str:
    bg_cls = "dark-bg" if dark else "light-bg"
    grid_cls = "grid-overlay" if dark else "grid-overlay-light"
    fg = "#FFFFFF" if dark else "#0F172A"
    sub = "#CBD8F5" if dark else "#475569"
    badge_bg = "rgba(139,169,255,0.18)" if dark else "#E0E7FF"
    badge_fg = "#DCE8FF" if dark else "#1E40AF"
    border_c = "rgba(255,255,255,0.14)" if dark else "#E2E8F0"
    logo_cls = "logo-box" if dark else "logo-box-light"
    footer_cta = "focus-download.vercel.app" if slide_num == total else "Swipe →"
    footer_pill_bg = "#2563EB" if slide_num == total else ("rgba(255,255,255,0.1)" if dark else "#0F172A")

    dots = ""
    for i in range(1, total + 1):
        w = 34 if i == slide_num else 10
        c = "#50E2D0" if (dark and i == slide_num) else ("#2563EB" if i == slide_num else ("rgba(255,255,255,0.25)" if dark else "#CBD5E1"))
        dots += f'<span style="width:{w}px; height:8px; border-radius:999px; background:{c}; display:inline-block;"></span>'

    body = f"""
    <div class="canvas {bg_cls}" style="padding:58px 60px 54px; display:flex; flex-direction:column; justify-content:space-between;">
      <div class="{grid_cls}"></div>

      <!-- Top brand bar -->
      <div style="position:relative; z-index:4; display:flex; align-items:center; justify-content:space-between;">
        <div style="display:flex; align-items:center; gap:12px;">
          <div class="{logo_cls}" style="width:44px; height:44px;">{FOCUS_LOGO}</div>
          <span style="font-size:26px; font-weight:800; letter-spacing:-0.04em; color:{fg};">Focus</span>
        </div>
        <span style="padding:7px 15px; border-radius:999px; background:{badge_bg}; color:{badge_fg}; font-size:14px; font-weight:750; letter-spacing:0.04em;">{badge}</span>
      </div>

      <!-- Title block -->
      <div style="position:relative; z-index:4; margin-top:24px;">
        <h1 style="font-size:56px; line-height:1.05; font-weight:800; letter-spacing:-0.042em; color:{fg}; margin-bottom:14px;">{title}</h1>
        <p style="font-size:22px; line-height:1.45; color:{sub}; max-width:900px; font-weight:450;">{subtitle}</p>
      </div>

      <!-- Middle content -->
      <div style="position:relative; z-index:4; flex:1; display:flex; flex-direction:column; justify-content:center; margin:24px 0;">
        {content_html}
      </div>

      <!-- Footer -->
      <div style="position:relative; z-index:4; display:flex; align-items:center; justify-content:space-between; padding-top:22px; border-top:1px solid {border_c};">
        <div style="display:flex; align-items:center; gap:8px;">{dots}</div>
        <span style="font-size:15px; color:{sub}; font-weight:650;">{slide_num} / {total}</span>
        <div style="padding:11px 20px; border-radius:999px; background:{footer_pill_bg}; color:#FFFFFF; font-size:16px; font-weight:750;">{footer_cta}</div>
      </div>
    </div>"""
    return wrap_doc(1080, 1350, body)


def page_carousel_1():
    content = f"""
    <div style="position:relative; width:100%;">
      {window_html("dashboard-new.jpg", "localhost:8484/dashboard")}
      <div style="margin-top:26px; display:grid; grid-template-columns:repeat(3, 1fr); gap:14px;">
        <div style="padding:16px 18px; border-radius:14px; background:rgba(255,255,255,0.08); border:1px solid rgba(255,255,255,0.14); text-align:center;">
          <div style="font-size:26px; font-weight:800; color:#50E2D0;">100%</div>
          <div style="font-size:14px; color:#DCE8FF; font-weight:600; margin-top:2px;">Local on-device data</div>
        </div>
        <div style="padding:16px 18px; border-radius:14px; background:rgba(255,255,255,0.08); border:1px solid rgba(255,255,255,0.14); text-align:center;">
          <div style="font-size:26px; font-weight:800; color:#8BA9FF;">3 OS</div>
          <div style="font-size:14px; color:#DCE8FF; font-weight:600; margin-top:2px;">macOS · Windows · Linux</div>
        </div>
        <div style="padding:16px 18px; border-radius:14px; background:rgba(255,255,255,0.08); border:1px solid rgba(255,255,255,0.14); text-align:center;">
          <div style="font-size:26px; font-weight:800; color:#FFD58A;">Free</div>
          <div style="font-size:14px; color:#DCE8FF; font-weight:600; margin-top:2px;">No subscription needed</div>
        </div>
      </div>
    </div>"""
    return carousel_slide(
        1, 5, "PRODUCT LAUNCH · v1.0.0",
        'Meet <span style="background:linear-gradient(90deg,#8BA9FF,#50E2D0);-webkit-background-clip:text;-webkit-text-fill-color:transparent;">Focus</span>.',
        "One local-first desktop workspace for tasks, timers, notes, an encrypted vault, leave tracking &amp; analytics.",
        content, dark=True
    )


def page_carousel_2():
    content = f"""
    <div style="display:grid; grid-template-columns:1fr; gap:20px;">
      <div style="display:flex; justify-content:flex-start;">
        <div style="width:76%;">
          {window_html("board-demo.jpg", "Daily board", light=True, compact=True)}
        </div>
      </div>
      <div style="display:flex; justify-content:flex-end; margin-top:-136px; position:relative; z-index:3;">
        <div style="width:72%;">
          {window_html("progress-demo.jpg", "Task detail & timer", light=True, compact=True)}
        </div>
      </div>
    </div>
    <div style="display:flex; gap:12px; margin-top:26px; flex-wrap:wrap; justify-content:center;">
      <span style="padding:9px 14px; border-radius:10px; background:#EFF6FF; border:1px solid #BFDBFE; color:#1E40AF; font-size:15px; font-weight:700;">3-Column Daily Kanban</span>
      <span style="padding:9px 14px; border-radius:10px; background:#F0FDFA; border:1px solid #99F6E4; color:#0F766E; font-size:15px; font-weight:700;">Live Task Timer &amp; Sessions</span>
      <span style="padding:9px 14px; border-radius:10px; background:#FFFBEB; border:1px solid #FDE68A; color:#B45309; font-size:15px; font-weight:700;">Reminders, Files &amp; Links</span>
    </div>"""
    return carousel_slide(
        2, 5, "01 · PLAN & EXECUTE",
        "Daily Board &amp; Task Timers",
        "Move work across Yet to start, In progress, and Completed — with live timers and a full progress timeline.",
        content, dark=False
    )


def page_carousel_3():
    content = f"""
    <div style="display:grid; grid-template-columns:1fr; gap:20px;">
      <div style="display:flex; justify-content:flex-start;">
        <div style="width:76%;">
          {window_html("remember-demo.jpg", "Remember library", light=True, compact=True)}
        </div>
      </div>
      <div style="display:flex; justify-content:flex-end; margin-top:-136px; position:relative; z-index:3;">
        <div style="width:72%;">
          {window_html("remember-vault-locked-demo.jpg", "Secure vault", light=True, compact=True)}
        </div>
      </div>
    </div>
    <div style="display:flex; gap:12px; margin-top:26px; flex-wrap:wrap; justify-content:center;">
      <span style="padding:9px 14px; border-radius:10px; background:#F5F3FF; border:1px solid #DDD6FE; color:#5B21B6; font-size:15px; font-weight:700;">Runbooks &amp; Collections</span>
      <span style="padding:9px 14px; border-radius:10px; background:#ECFDF5; border:1px solid #A7F3D0; color:#047857; font-size:15px; font-weight:700;">AES-256-GCM Encrypted</span>
      <span style="padding:9px 14px; border-radius:10px; background:#EFF6FF; border:1px solid #BFDBFE; color:#1E40AF; font-size:15px; font-weight:700;">Local Decrypt · 10m Auto-lock</span>
    </div>"""
    return carousel_slide(
        3, 5, "02 · KNOWLEDGE & SECURITY",
        "Remember &amp; Secure Vault",
        "Save checklists, runbooks, and references right beside your tasks — and lock secrets locally with your passphrase.",
        content, dark=False
    )


def page_carousel_4():
    content = f"""
    <div style="display:grid; grid-template-columns:1fr; gap:20px;">
      <div style="display:flex; justify-content:flex-start;">
        <div style="width:76%;">
          {window_html("analytics-demo.jpg", "Analytics", light=True, compact=True)}
        </div>
      </div>
      <div style="display:flex; justify-content:flex-end; margin-top:-136px; position:relative; z-index:3;">
        <div style="width:72%;">
          {window_html("leave-work-demo.jpg", "Leave and Work", light=True, compact=True)}
        </div>
      </div>
    </div>
    <div style="display:flex; gap:12px; margin-top:26px; flex-wrap:wrap; justify-content:center;">
      <span style="padding:9px 14px; border-radius:10px; background:#EFF6FF; border:1px solid #BFDBFE; color:#1E40AF; font-size:15px; font-weight:700;">Activity &amp; Heatmap Trends</span>
      <span style="padding:9px 14px; border-radius:10px; background:#F0FDFA; border:1px solid #99F6E4; color:#0F766E; font-size:15px; font-weight:700;">Office / WFH / Leave Calendar</span>
      <span style="padding:9px 14px; border-radius:10px; background:#FFFBEB; border:1px solid #FDE68A; color:#B45309; font-size:15px; font-weight:700;">CSV &amp; Excel Exports</span>
    </div>"""
    return carousel_slide(
        4, 5, "03 · INSIGHTS & WORK LOG",
        "Analytics &amp; Leave Tracking",
        "Track completion trends, time by category, Office vs WFH days, and leave balances — all without leaving Focus.",
        content, dark=False
    )


def page_carousel_5():
    rows = [
        ("macOS", "Disk image · DMG · 153 MB", "Applications installer + menu bar tray", MACOS_LOGO),
        ("Windows x64", "Installer · EXE · 145 MB", "Ready-to-run installer + Start menu launcher", WINDOWS_LOGO),
        ("Linux x64", "Portable · ZIP · 271 MB", "Zero-install archive · bash bin/focus run", LINUX_LOGO),
    ]
    rows_html = ""
    for name, meta, desc, logo in rows:
        rows_html += f"""
        <div style="display:flex; align-items:center; gap:20px; padding:24px 26px; border-radius:18px; background:rgba(255,255,255,0.07); border:1px solid rgba(139,169,255,0.28);">
          <div style="width:52px; height:52px; border-radius:14px; background:#FFFFFF; padding:9px; flex:none; display:grid; place-items:center;">{logo}</div>
          <div style="flex:1;">
            <div style="font-size:25px; font-weight:800; color:#FFFFFF; letter-spacing:-0.02em;">{name}</div>
            <div style="font-size:16px; color:#CBD8F5; margin-top:3px;">{desc}</div>
          </div>
          <div style="text-align:right; font-size:15px; font-weight:700; color:#50E2D0; white-space:nowrap;">{meta}</div>
        </div>"""

    content = f"""
    <div style="display:flex; flex-direction:column; gap:18px;">
      {rows_html}
    </div>
    <div style="margin-top:34px; padding:28px 30px; border-radius:20px; background:linear-gradient(135deg, #2563EB 0%, #1D4ED8 100%); box-shadow:0 20px 44px rgba(37,99,235,0.45); display:flex; align-items:center; justify-content:space-between;">
      <div>
        <div style="font-size:15px; font-weight:700; color:#DBEAFE; letter-spacing:0.05em; text-transform:uppercase;">Download Free · v1.0.0</div>
        <div style="font-size:32px; font-weight:800; color:#FFFFFF; letter-spacing:-0.03em; margin-top:4px;">focus-download.vercel.app</div>
      </div>
      <div style="width:58px; height:58px; border-radius:16px; background:rgba(255,255,255,0.18); display:grid; place-items:center;">
        {icon_svg("download", "#FFFFFF", 28)}
      </div>
    </div>
    <div style="margin-top:22px; text-align:center; font-size:16px; color:#94A3B8; font-weight:600;">
      Free to use · No credit card required · 100% local on your machine
    </div>"""
    return carousel_slide(
        5, 5, "GET STARTED TODAY",
        "Download Focus Free",
        "No cloud account. No subscription. A complete suite of tools with full backup &amp; restore.",
        content, dark=True
    )


def render(html_path: Path, out_png: Path, w: int, h: int, scale: int = 2):
    user_data_dir = Path("/tmp/focus-poster-chrome")
    user_data_dir.mkdir(parents=True, exist_ok=True)
    cmd = [
        CHROME,
        "--headless=new",
        "--disable-gpu",
        "--run-all-compositor-stages-before-draw",
        "--hide-scrollbars",
        "--no-sandbox",
        "--disable-dev-shm-usage",
        "--allow-file-access-from-files",
        f"--user-data-dir={user_data_dir}",
        "--no-first-run",
        f"--force-device-scale-factor={scale}",
        f"--window-size={w},{h}",
        f"--screenshot={out_png}",
        html_path.as_uri(),
    ]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0 or not out_png.exists():
        print(f"FAILED: {out_png.name}\n{res.stderr}", file=sys.stderr)
        sys.exit(1)
    size_kb = out_png.stat().st_size // 1024
    print(f"Rendered {out_png.relative_to(KIT_DIR)} ({w*scale}x{h*scale}, {size_kb} KB)")


def main():
    jobs = [
        ("01-launch-poster-portrait.html", KIT_DIR / "01-launch-poster-portrait.png", 1080, 1350, 2, page_01_launch_poster),
        ("02-hero-banner-landscape.html", KIT_DIR / "02-hero-banner-landscape.png", 1600, 900, 2, page_02_hero_banner),
        ("03-product-showcase-grid.html", KIT_DIR / "03-product-showcase-grid.png", 1200, 1200, 2, page_03_showcase_grid),
        ("04-cross-platform-download.html", KIT_DIR / "04-cross-platform-download.png", 1600, 900, 2, page_04_cross_platform),
        ("05-og-link-preview.html", KIT_DIR / "05-og-link-preview.png", 1200, 630, 2, page_05_og_thumbnail),
        ("carousel-1-cover.html", CAROUSEL_DIR / "carousel-1-cover.png", 1080, 1350, 2, page_carousel_1),
        ("carousel-2-board-timers.html", CAROUSEL_DIR / "carousel-2-board-timers.png", 1080, 1350, 2, page_carousel_2),
        ("carousel-3-remember-vault.html", CAROUSEL_DIR / "carousel-3-remember-vault.png", 1080, 1350, 2, page_carousel_3),
        ("carousel-4-analytics-leave.html", CAROUSEL_DIR / "carousel-4-analytics-leave.png", 1080, 1350, 2, page_carousel_4),
        ("carousel-5-cta.html", CAROUSEL_DIR / "carousel-5-cta.png", 1080, 1350, 2, page_carousel_5),
    ]
    for html_name, out_png, w, h, scale, fn in jobs:
        html_path = SCRIPT_DIR / html_name
        html_path.write_text(fn(), encoding="utf-8")
        render(html_path, out_png, w, h, scale)


if __name__ == "__main__":
    main()
