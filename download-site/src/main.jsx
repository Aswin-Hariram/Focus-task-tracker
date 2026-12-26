import React, { useEffect, useRef, useState } from 'react';
import {
  ArrowDownToLine,
  BookOpen,
  Box,
  Check,
  ChevronDown,
  ClipboardList,
  Copy,
  FileText,
  FolderArchive,
  Globe,
  HardDrive,
  Monitor,
  Moon,
  Settings,
  Shield,
  Sun,
  Terminal,
  Zap,
} from 'lucide-react';
import { createRoot } from 'react-dom/client';
import { appVersion, platforms } from './platforms';
import { MacOSLogo, platformLogos, WindowsLogo } from './components/PlatformLogos';
import AdminPage from './components/AdminPage';
import DocsPage from './components/DocsPage';
import FeatureCarousel from './FeatureCarousel';
import './styles.css';

const appUrl = 'http://localhost:8484';
const sectionIds = ['download', 'setup', 'requirements', 'releases'];

function detectPlatform() {
  const ua = navigator.userAgent || '';
  if (/Android|iPhone|iPad|iPod|CrOS|Mobile/i.test(ua)) return null;
  const system = navigator.userAgentData?.platform || navigator.platform || '';
  if (/^win/i.test(system)) return 'windows';
  if (/^linux/i.test(system)) return 'linux';
  if (/^mac/i.test(system)) return 'mac';
  return null;
}

function legacyCopy(text) {
  const textarea = document.createElement('textarea');
  textarea.value = text;
  textarea.setAttribute('readonly', '');
  textarea.style.position = 'fixed';
  textarea.style.opacity = '0';
  document.body.appendChild(textarea);
  textarea.select();
  const ok = document.execCommand('copy');
  document.body.removeChild(textarea);
  return ok;
}

function Commands({ command }) {
  const [feedback, setFeedback] = useState('');
  const [copied, setCopied] = useState(false);
  const timeout = useRef();

  useEffect(() => () => clearTimeout(timeout.current), []);

  async function copy() {
    clearTimeout(timeout.current);
    let ok = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(command);
        ok = true;
      } else {
        ok = legacyCopy(command);
      }
    } catch {
      try {
        ok = legacyCopy(command);
      } catch {
        ok = false;
      }
    }

    if (ok) {
      setCopied(true);
      setFeedback('Copied to clipboard');
    } else {
      setCopied(false);
      setFeedback('Select the command above to copy it.');
    }
    timeout.current = setTimeout(() => {
      setCopied(false);
      setFeedback('');
    }, 4000);
  }

  return (
    <div className="commands">
      <pre><code>{command}</code></pre>
      <button type="button" onClick={copy}>
        {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
        <span>{copied ? 'Copied' : 'Copy'}</span>
      </button>
      <span className="copy-feedback" role="status" aria-live="polite">{feedback}</span>
    </div>
  );
}

function StepIcon({ icon }) {
  switch (icon) {
    case 'disk':
      return <HardDrive size={24} aria-hidden="true" />;
    case 'package':
      return <Box size={24} aria-hidden="true" />;
    case 'finder':
      return <MacOSLogo size={28} aria-hidden="true" />;
    case 'windows':
      return <WindowsLogo size={24} aria-hidden="true" />;
    case 'archive':
      return <FolderArchive size={24} aria-hidden="true" />;
    case 'terminal':
      return <Terminal size={24} aria-hidden="true" />;
    case 'browser':
    default:
      return <Globe size={24} aria-hidden="true" />;
  }
}

function PlatformSelect({ value, onChange }) {
  const [open, setOpen] = useState(false);
  const containerRef = useRef(null);
  const active = platforms.find((p) => p.id === value) || platforms[0];
  const ActiveLogo = platformLogos[active.id];

  useEffect(() => {
    if (!open) return;
    function onPointerDown(event) {
      if (containerRef.current && !containerRef.current.contains(event.target)) {
        setOpen(false);
      }
    }
    function onKeyDown(event) {
      if (event.key === 'Escape') {
        setOpen(false);
        return;
      }
      const idx = platforms.findIndex((p) => p.id === value);
      if (event.key === 'ArrowDown') {
        event.preventDefault();
        onChange(platforms[(idx + 1) % platforms.length].id);
      } else if (event.key === 'ArrowUp') {
        event.preventDefault();
        onChange(platforms[(idx - 1 + platforms.length) % platforms.length].id);
      } else if (event.key === 'Home') {
        event.preventDefault();
        onChange(platforms[0].id);
      } else if (event.key === 'End') {
        event.preventDefault();
        onChange(platforms[platforms.length - 1].id);
      }
    }
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open, value, onChange]);

  return (
    <div
      className="os-select"
      ref={containerRef}
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) {
          setOpen(false);
        }
      }}
    >
      <button
        type="button"
        id="platform"
        className="os-select-trigger"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? 'platform-listbox' : undefined}
        onClick={() => setOpen((prev) => !prev)}
      >
        <span className="os-select-value">
          <ActiveLogo size={20} aria-hidden="true" />
          <span>{active.name}</span>
        </span>
        <ChevronDown size={18} className={open ? 'os-chevron open' : 'os-chevron'} aria-hidden="true" />
      </button>
      {open && (
        <ul id="platform-listbox" className="os-select-menu" role="listbox" aria-labelledby="platform-label">
          {platforms.map((platform) => {
            const Logo = platformLogos[platform.id];
            const isSelected = platform.id === value;
            return (
              <li
                key={platform.id}
                role="option"
                tabIndex={isSelected ? 0 : -1}
                aria-selected={isSelected}
                className={isSelected ? 'os-option selected' : 'os-option'}
                onClick={() => {
                  onChange(platform.id);
                  setOpen(false);
                }}
                onKeyDown={(event) => {
                  if (event.key === 'Enter' || event.key === ' ') {
                    event.preventDefault();
                    onChange(platform.id);
                    setOpen(false);
                  }
                }}
              >
                <Logo size={20} aria-hidden="true" />
                <span>{platform.name}</span>
                {isSelected && <Check size={15} className="os-check" aria-hidden="true" />}
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}

function SetupIllustration() {
  return (
    <div className="setup-illustration" aria-hidden="true">
      <img src="./setup-illustration.svg" alt="" width="520" height="340" />
    </div>
  );
}

function useActiveSection() {
  const [activeSection, setActiveSection] = useState('download');

  useEffect(() => {
    const targets = sectionIds
      .map((id) => document.getElementById(id))
      .filter(Boolean);
    if (!targets.length || typeof IntersectionObserver === 'undefined') return;

    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries
          .filter((entry) => entry.isIntersecting)
          .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (visible.length) {
          setActiveSection(visible[0].target.id);
        }
      },
      { rootMargin: '-20% 0px -60% 0px', threshold: [0, 0.25] }
    );

    targets.forEach((el) => observer.observe(el));
    return () => observer.disconnect();
  }, []);

  return activeSection;
}

function ThemeToggle() {
  const [theme, setTheme] = useState(() => {
    const attr = document.documentElement.getAttribute('data-theme');
    if (attr === 'dark' || attr === 'light') return attr;
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  });

  function toggleTheme() {
    const next = theme === 'dark' ? 'light' : 'dark';
    document.documentElement.classList.add('theme-transition');
    document.documentElement.setAttribute('data-theme', next);
    try {
      localStorage.setItem('focus-download-theme', next);
    } catch {
      // Ignore storage restrictions.
    }
    setTheme(next);
    window.setTimeout(() => {
      document.documentElement.classList.remove('theme-transition');
    }, 240);
  }

  return (
    <button
      type="button"
      className="hero-theme-toggle"
      onClick={toggleTheme}
      aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
      title={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
    >
      {theme === 'dark' ? <Sun size={16} aria-hidden="true" /> : <Moon size={16} aria-hidden="true" />}
    </button>
  );
}

function useScrollReveal(deps) {
  useEffect(() => {
    const selectors = [
      '.downloads-header',
      '.platform-card',
      '.download-trust-strip',
      '.setup-heading',
      '.requirements-header',
      '.req-card',
      '.req-shared-note',
      '.releases-header',
      '.release-card',
      '.site-footer .footer-content',
    ];
    const elements = Array.from(document.querySelectorAll(selectors.join(',')));
    if (!elements.length) return;

    const reduceMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    if (reduceMotion || typeof IntersectionObserver === 'undefined') {
      elements.forEach((el) => el.classList.add('reveal', 'is-visible'));
      return;
    }

    elements.forEach((el, idx) => {
      el.classList.add('reveal');
      const siblingIndex = Array.from(el.parentElement?.children || []).indexOf(el);
      const delay = el.matches('.platform-card, .req-card')
        ? Math.max(0, siblingIndex) * 85
        : (idx % 3) * 40;
      el.style.setProperty('--reveal-delay', `${delay}ms`);
    });

    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            entry.target.classList.add('is-visible');
            observer.unobserve(entry.target);
          }
        });
      },
      { rootMargin: '0px 0px -8% 0px', threshold: 0.08 }
    );

    elements.forEach((el) => observer.observe(el));
    return () => observer.disconnect();
  }, deps);
}

function getViewFromLocation() {
  if (/\/admin\/?$/.test(window.location.pathname)) return 'admin';
  if (window.location.hash === '#docs') return 'docs';
  return 'site';
}

function App() {
  const [view, setView] = useState(getViewFromLocation);
  const [recommended] = useState(detectPlatform);
  const [selected, setSelected] = useState(() => recommended || 'mac');
  const activeSection = useActiveSection();
  const [scrolled, setScrolled] = useState(false);
  useScrollReveal([view]);

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 36);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);
  const preferred = recommended ? platforms.find((platform) => platform.id === recommended) : null;
  const PreferredLogo = recommended ? platformLogos[recommended] : ArrowDownToLine;
  const active = platforms.find((platform) => platform.id === selected) || platforms[0];

  useEffect(() => {
    const syncHash = () => setView(getViewFromLocation());
    window.addEventListener('hashchange', syncHash);
    return () => window.removeEventListener('hashchange', syncHash);
  }, []);

  if (view === 'admin') {
    const downloadPath = window.location.pathname.replace(/admin\/?$/, '');
    return (
      <AdminPage
        downloadPath={downloadPath}
        onBack={() => window.location.assign(downloadPath)}
      />
    );
  }

  if (view === 'docs') {
    return (
      <DocsPage
        onBack={() => {
          window.location.hash = 'top';
          setView('site');
          window.scrollTo({ top: 0, behavior: 'auto' });
        }}
      />
    );
  }
  const requirementsByPlatform = {
    mac: [
      { label: 'Architecture', value: 'Supported Mac architecture (check DMG)' },
      { label: 'Runtime', value: 'Bundled inside Focus.app' },
      { label: 'Installer size', value: platforms[0].download.size || 'Unavailable' },
      { label: 'Browser & port', value: 'Modern browser · localhost:8484' },
    ],
    windows: [
      { label: 'OS & arch', value: '64-bit Windows (x64)' },
      { label: 'Runtime', value: 'Java bundled · VC++ Redistributable (x64)' },
      { label: 'Installer size', value: platforms[1].download.size || 'Unavailable' },
      { label: 'Browser & port', value: 'Modern browser · localhost:8484' },
    ],
    linux: [
      { label: 'OS & arch', value: '64-bit Linux (x64) with glibc' },
      { label: 'Runtime', value: 'Java 17 or later installed' },
      { label: 'Package size', value: platforms[2].download.size || 'Unavailable' },
      { label: 'Browser & port', value: 'Modern browser · localhost:8484' },
    ],
  };

  return (
    <>
      <a className="skip-link" href="#main-content">Skip to main content</a>
      <header className={`floating-topbar${scrolled ? ' is-scrolled' : ''}`}>
        <div className="hero-top">
          <a className="hero-brand" href="#top">
            <img src="./focus-logo.svg" alt="" width="34" height="34" />
            <span>Focus</span>
          </a>
          <nav className="hero-nav" aria-label="Page sections">
            <a href="#download" className={activeSection === 'download' ? 'is-active' : undefined} aria-current={activeSection === 'download' ? 'location' : undefined}>Downloads</a>
            <a href="#setup" className={activeSection === 'setup' ? 'is-active' : undefined} aria-current={activeSection === 'setup' ? 'location' : undefined}>Setup</a>
            <a href="#requirements" className={activeSection === 'requirements' ? 'is-active' : undefined} aria-current={activeSection === 'requirements' ? 'location' : undefined}>Requirements</a>
            <a href="#releases" className={activeSection === 'releases' ? 'is-active' : undefined} aria-current={activeSection === 'releases' ? 'location' : undefined}>Releases</a>
          </nav>
          <div className="hero-top-actions">
            <ThemeToggle />
            <a
              className="hero-docs-link"
              href="#docs"
              onClick={(event) => {
                event.preventDefault();
                window.location.hash = 'docs';
                setView('docs');
              }}
            >
              <BookOpen size={16} aria-hidden="true" />
              <span>Docs</span>
            </a>
          </div>
        </div>
      </header>
      <main id="main-content" tabIndex={-1}>
        <section className="hero" id="top" aria-labelledby="hero-title">
          <div className="wrap hero-layout">
            <div className="hero-content">
              <span className="hero-label">v{appVersion}</span>
              <h1 id="hero-title">Get Focus for Your Platform</h1>
              <p className="hero-copy">A desktop workspace to organize tasks, track progress, and review your work. Available for macOS, Windows, and Linux.</p>
              <ul className="hero-benefits">
                <li><Zap aria-hidden="true" /> Local desktop app</li>
                <li><Shield aria-hidden="true" /> On-device storage</li>
                <li><Monitor aria-hidden="true" /> Cross-platform</li>
              </ul>
              <div className="hero-actions">
                {preferred ? (
                  <div className="hero-split-cta">
                    <a
                      className="primary split-primary"
                      href={preferred.download.href || '#download'}
                      download={preferred.download.href ? true : undefined}
                    >
                      <PreferredLogo size={18} aria-hidden="true" /> Download for {preferred.name}
                    </a>
                    <a className="hero-platform-menu" href="#download" aria-label="Choose another platform">
                      <ChevronDown size={18} aria-hidden="true" />
                    </a>
                  </div>
                ) : (
                  <a className="primary" href="#download">
                    <ArrowDownToLine size={18} aria-hidden="true" /> Choose Your Platform
                  </a>
                )}
                <a className="primary hero-secondary" href="#setup">
                  <BookOpen size={18} aria-hidden="true" /> Installation Guide
                </a>
              </div>
              <p className="hero-platforms" id="availability">
                <span><Check size={15} aria-hidden="true" /> Free to use</span>
                <span className="dot" aria-hidden="true">·</span>
                <span>No credit card required</span>
                <span className="dot" aria-hidden="true">·</span>
                <span>v{appVersion}</span>
              </p>
            </div>
            <div className="product-preview" id="features">
              <FeatureCarousel />
            </div>
          </div>
        </section>
        <section className="platform-section" id="download" aria-labelledby="downloads-title">
          <div className="wrap section-inner">
            <div className="downloads-header">
              <span className="guide-badge">
                <ArrowDownToLine size={14} aria-hidden="true" /> v{appVersion} Installers
              </span>
              <h2 id="downloads-title">Choose Your <span>Platform</span></h2>
              <p className="section-copy">Download the latest version of Focus (v{appVersion}) for your operating system.</p>
            </div>
            <div className="platform-grid">
              {platforms.map((platform) => {
                const PlatformLogo = platformLogos[platform.id];
                const isRecommended = platform.id === recommended;
                const highlights = {
                  mac: ['Installs to Applications folder', 'Menu bar tray & quick launch', 'On-device local database'],
                  windows: ['Java runtime bundled inside', 'Start menu launcher included', 'On-device local database'],
                  linux: ['Portable zero-install ZIP archive', 'Launch with bash bin/focus run', 'On-device local database'],
                }[platform.id] || [];
                return (
                  <article className={`platform-card platform-card-rich${isRecommended ? ' recommended' : ''}`} key={platform.id}>
                    <div className="platform-card-heading">
                      <span className={`platform-icon platform-icon-lg ${platform.id}`} aria-hidden="true">
                        <PlatformLogo size={28} />
                      </span>
                      <div>
                        <div className="platform-card-title">
                          <h3>{platform.name}</h3>
                          {isRecommended && <span className="recommendation">Recommended</span>}
                        </div>
                        <p className="package-type">{platform.distribution}</p>
                      </div>
                    </div>
                    <p className="package-requirements">{platform.requirements}</p>
                    <ul className="platform-highlights">
                      {highlights.map((item) => (
                        <li key={item}>
                          <Check size={15} aria-hidden="true" />
                          <span>{item}</span>
                        </li>
                      ))}
                    </ul>
                    {platform.download.href ? (
                      <a className="download-link" href={platform.download.href} download>
                        <ArrowDownToLine size={18} aria-hidden="true" />
                        <span>
                          {platform.download.label} (v{appVersion})
                          {platform.download.size && <span className="file-size"> · {platform.download.size}</span>}
                        </span>
                        <span className="sr-only"> for {platform.name}</span>
                      </a>
                    ) : (
                      <span className="download-link unavailable">Package unavailable</span>
                    )}
                    <a className="setup-link" href="#setup" onClick={() => setSelected(platform.id)}>
                      Setup instructions<span className="sr-only"> for {platform.name}</span> <span aria-hidden="true">→</span>
                    </a>
                  </article>
                );
              })}
            </div>
            <div className="download-trust-strip">
              <div>
                <Shield size={18} aria-hidden="true" />
                <span><strong>100% Local Storage</strong> — Your data stays on your device</span>
              </div>
              <div>
                <Zap size={18} aria-hidden="true" />
                <span><strong>Fast Setup</strong> — Ready at <code>localhost:8484</code> in minutes</span>
              </div>
              <div>
                <Monitor size={18} aria-hidden="true" />
                <span><strong>Cross-Platform</strong> — macOS, Windows, and Linux</span>
              </div>
            </div>
          </div>
        </section>
        <section className="setup-section" id="setup" aria-labelledby="setup-title">
          <div className="wrap setup section-inner">
            <div className="setup-heading">
              <span className="guide-badge">
                <Settings size={14} aria-hidden="true" /> Installation Guide
              </span>
              <h2 id="setup-title">Set up <span>Focus</span></h2>
              <p className="section-copy">Install the package, then open your local workspace.</p>
              <div className="platform-picker">
                <label id="platform-label" htmlFor="platform">Operating system</label>
                <PlatformSelect value={selected} onChange={setSelected} />
              </div>
              <SetupIllustration />
            </div>
            <div className="guide" key={active.id}>
              <p className="requirements">
                <span className="req-label">
                  <ClipboardList size={18} aria-hidden="true" />
                  <strong>Requirements</strong>
                </span>
                <span className="req-divider" aria-hidden="true" />
                <span className="req-text">{active.requirements}</span>
              </p>
              <ol className="steps">
                {active.steps.map((step) => (
                  <li key={step.title}>
                    <div className="step-card">
                      <span className="step-icon">
                        <StepIcon icon={step.icon} />
                      </span>
                      <div className="step-body">
                        <h3>{step.title}</h3>
                        <p>{step.detail}</p>
                        {step.command && <Commands command={step.command} />}
                      </div>
                    </div>
                  </li>
                ))}
                <li>
                  <div className="step-card">
                    <span className="step-icon">
                      <StepIcon icon="browser" />
                    </span>
                    <div className="step-body">
                      <h3>Open Focus in your browser</h3>
                      <p>
                        Go to <a className="app-url-pill" href={appUrl}>{appUrl}</a> and create your account to start a workspace.
                      </p>
                    </div>
                  </div>
                </li>
              </ol>
            </div>
          </div>
        </section>
        <section className="requirements-section" id="requirements" aria-labelledby="requirements-title">
          <div className="wrap section-inner">
            <div className="requirements-header">
              <span className="guide-badge">
                <Monitor size={14} aria-hidden="true" /> Compatibility
              </span>
              <h2 id="requirements-title">System <span>Requirements</span></h2>
              <p className="section-copy">Everything you need to install and run Focus locally on your computer.</p>
            </div>
            <div className="requirements-grid">
              {platforms.map((platform) => {
                const PlatformLogo = platformLogos[platform.id];
                const isRecommended = platform.id === recommended;
                const specs = requirementsByPlatform[platform.id] || [];
                return (
                  <article
                    className={`req-card${isRecommended ? ' recommended' : ''}`}
                    key={platform.id}
                  >
                    <div className="req-card-head">
                      <span className={`platform-icon ${platform.id}`} aria-hidden="true">
                        <PlatformLogo size={24} />
                      </span>
                      <div>
                        <h3>{platform.name}</h3>
                        <p>{platform.distribution}</p>
                      </div>
                      {isRecommended && <span className="recommendation req-card-badge">Your OS</span>}
                    </div>
                    <dl className="req-specs">
                      {specs.map((spec) => (
                        <div key={spec.label}>
                          <dt>{spec.label}</dt>
                          <dd>{spec.value}</dd>
                        </div>
                      ))}
                    </dl>
                  </article>
                );
              })}
            </div>
            <div className="req-shared-note">
              <Shield size={18} aria-hidden="true" />
              <p>
                <strong>Local-first storage:</strong> All tasks, attachments, and database files stay on your device. No internet connection or external database is required after installation.
              </p>
            </div>
          </div>
        </section>
        <section className="releases-section" id="releases" aria-labelledby="releases-title">
          <div className="wrap section-inner">
            <div className="releases-header">
              <div>
                <span className="guide-badge">
                  <FileText size={14} aria-hidden="true" /> Changelog
                </span>
                <h2 id="releases-title">Release <span>History</span></h2>
                <p className="section-copy">Track updates, new features, and platform package releases for Focus.</p>
              </div>
            </div>
            <div className="release-list">
              <article className="release-card">
                <div className="release-meta">
                  <div className="release-version-row">
                    <span className="release-version">v{appVersion}</span>
                    <span className="release-tag">Latest</span>
                  </div>
                  <p className="release-date">Initial Public Release</p>
                </div>
                <div className="release-body">
                  <h3>Focus Desktop {appVersion}</h3>
                  <ul className="release-highlights">
                    <li><Check size={16} aria-hidden="true" /><span>Cross-platform installers for macOS (DMG), Windows x64 (EXE with bundled Java), and Linux x64 (ZIP).</span></li>
                    <li><Check size={16} aria-hidden="true" /><span>Dashboard with daily calendar view, task totals, and overdue tracking.</span></li>
                    <li><Check size={16} aria-hidden="true" /><span>Daily Board Kanban workflow with category filters and status columns.</span></li>
                    <li><Check size={16} aria-hidden="true" /><span>Progress Timeline with updates, reminders, task timer, notes, and attachments.</span></li>
                    <li><Check size={16} aria-hidden="true" /><span>Analytics overview with date-range filtering, status breakdown, and time tracked by category.</span></li>
                    <li><Check size={16} aria-hidden="true" /><span>Local-first storage served at <code>localhost:8484</code> for offline personal productivity.</span></li>
                  </ul>
                  <div className="release-links">
                    <a href="#download"><ArrowDownToLine size={15} aria-hidden="true" /> Download v{appVersion}</a>
                  </div>
                </div>
              </article>
            </div>
          </div>
        </section>
      </main>
      <footer className="site-footer">
        <div className="wrap footer-content">
          <div className="footer-brand">
            <a className="brand" href="#top"><img src="./focus-logo.svg" alt="" width="28" height="28" /> Focus</a>
            <span className="footer-meta">v{appVersion} · Local-first productivity tracker</span>
          </div>
          <nav className="footer-links" aria-label="Footer navigation">
            <a href="#download">Downloads</a>
            <a href="#setup">Setup Guide</a>
            <a href="#requirements">Requirements</a>
            <a href="#releases">Release History</a>
          </nav>
        </div>
      </footer>
    </>
  );
}

createRoot(document.getElementById('root')).render(<App />);
