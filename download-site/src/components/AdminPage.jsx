import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowLeft,
  Check,
  CheckCircle2,
  FileUp,
  KeyRound,
  Loader2,
  Lock,
  Trash2,
  UploadCloud,
} from 'lucide-react';
import { appVersion, source } from '../platforms';
import { LinuxLogo, MacOSLogo, WindowsLogo } from './PlatformLogos';

const DEFAULT_REPO = source.repository.replace(/^https?:\/\/github\.com\//, '').replace(/\/$/, '');
const ADMIN_KEY_SALT = '790e889ac71270562fe162e8584a48f7';
const ADMIN_KEY_HASH = '9e438d31e06089460f9745ea4edf70393f1b2cb52777201f7b03562072d84b66';
const ADMIN_KEY_ITERATIONS = 100000;
const SESSION_UNLOCK_KEY = 'focus_admin_unlocked';
const VALID_TAG_RE = /^[A-Za-z0-9._\-/+]+$/;

function hexToBytes(hex) {
  const bytes = new Uint8Array(hex.length / 2);
  for (let i = 0; i < hex.length; i += 2) {
    bytes[i / 2] = parseInt(hex.slice(i, i + 2), 16);
  }
  return bytes;
}

async function verifyAdminKey(candidate) {
  if (!crypto?.subtle) {
    throw new Error('Secure crypto API is unavailable in this browser context. Use HTTPS or localhost.');
  }
  const encoder = new TextEncoder();
  const baseKey = await crypto.subtle.importKey(
    'raw',
    encoder.encode(candidate),
    { name: 'PBKDF2' },
    false,
    ['deriveBits']
  );
  const derived = await crypto.subtle.deriveBits(
    {
      name: 'PBKDF2',
      salt: hexToBytes(ADMIN_KEY_SALT),
      iterations: ADMIN_KEY_ITERATIONS,
      hash: 'SHA-256',
    },
    baseKey,
    256
  );
  const actual = new Uint8Array(derived);
  const expected = hexToBytes(ADMIN_KEY_HASH);
  if (actual.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < actual.length; i += 1) {
    diff |= actual[i] ^ expected[i];
  }
  return diff === 0;
}

const PLATFORM_SLOTS = [
  {
    id: 'mac',
    name: 'macOS',
    subtitle: 'Disk image (.dmg)',
    accept: '.dmg,.zip',
    Logo: MacOSLogo,
  },
  {
    id: 'windows',
    name: 'Windows',
    subtitle: 'Installer (.exe, .msi)',
    accept: '.exe,.msi,.zip',
    Logo: WindowsLogo,
  },
  {
    id: 'linux',
    name: 'Linux',
    subtitle: 'Portable package (.zip)',
    accept: '.zip,.tar.gz,.AppImage',
    Logo: LinuxLogo,
  },
];

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const mb = bytes / (1024 * 1024);
  if (mb >= 1) return mb >= 100 ? `${Math.round(mb)} MB` : `${mb.toFixed(1)} MB`;
  return `${Math.round(bytes / 1024)} KB`;
}

function uploadAssetWithProgress({ url, file, token, onProgress }) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', url, true);
    xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    xhr.setRequestHeader('Accept', 'application/vnd.github+json');
    xhr.setRequestHeader('X-GitHub-Api-Version', '2022-11-28');
    xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && typeof onProgress === 'function') {
        const percent = Math.min(100, Math.round((event.loaded / event.total) * 100));
        onProgress(percent);
      }
    };

    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve();
        return;
      }
      let message = `Upload failed (HTTP ${xhr.status}).`;
      try {
        const parsed = JSON.parse(xhr.responseText);
        if (parsed?.message) message = parsed.message;
      } catch {
        // ignore JSON parse error
      }
      reject(new Error(message));
    };

    xhr.onerror = () => reject(new Error('Network error while uploading installer.'));
    xhr.onabort = () => reject(new Error('Upload was aborted.'));
    xhr.send(file);
  });
}

function UploadSlot({ slot, entry, onSelect, onRemove, disabled }) {
  const inputRef = useRef(null);
  const [dragging, setDragging] = useState(false);
  const { Logo } = slot;

  function handleFiles(files) {
    const file = files?.[0];
    if (file && !disabled) onSelect(slot.id, file);
  }

  return (
    <article
      className={`admin-upload-card${dragging ? ' dragging' : ''}${entry ? ' has-file' : ''}`}
      onDragOver={(e) => {
        if (!e.dataTransfer.types.includes('Files')) return;
        e.preventDefault();
        e.dataTransfer.dropEffect = disabled ? 'none' : 'copy';
        if (!disabled) setDragging(true);
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={(e) => {
        e.preventDefault();
        setDragging(false);
        handleFiles(e.dataTransfer.files);
      }}
      onPaste={(e) => {
        if (disabled) return;
        const { files, items } = e.clipboardData;
        const pasted = files.length ? files : Array.from(items || [])
          .filter((item) => item.kind === 'file')
          .map((item) => item.getAsFile())
          .filter(Boolean);
        if (!pasted.length) return;
        e.preventDefault();
        handleFiles(pasted);
      }}
    >
      <div className="admin-slot-head">
        <span className={`platform-icon ${slot.id}`} aria-hidden="true">
          <Logo size={24} />
        </span>
        <div>
          <h3>{slot.name}</h3>
          <p>{slot.subtitle}</p>
        </div>
        {entry?.status === 'uploaded' && (
          <span className="admin-status-pill success">
            <Check size={12} aria-hidden="true" /> Uploaded
          </span>
        )}
        {entry?.status === 'uploading' && (
          <span className="admin-status-pill uploading">
            <Loader2 size={12} className="spin" aria-hidden="true" /> {entry.progress ?? 0}%
          </span>
        )}
        {entry?.status === 'error' && (
          <span className="admin-status-pill error">Failed</span>
        )}
      </div>

      <input
        ref={inputRef}
        type="file"
        accept={slot.accept}
        className="sr-only"
        disabled={disabled}
        onChange={(e) => {
          handleFiles(e.target.files);
          e.target.value = '';
        }}
      />

      {!entry ? (
        <button
          type="button"
          className="admin-dropzone"
          disabled={disabled}
          onClick={() => inputRef.current?.click()}
        >
          <FileUp size={22} aria-hidden="true" />
          <span><strong>Click to upload</strong>, drop or paste a file</span>
          <small>Accepted: {slot.accept}</small>
        </button>
      ) : (
        <div className="admin-file-summary">
          <div className="admin-file-row">
            <div className="admin-file-info">
              <strong title={entry.file.name}>{entry.file.name}</strong>
              <span>{formatBytes(entry.file.size)}</span>
            </div>
            <button
              type="button"
              className="admin-icon-btn"
              aria-label={`Remove ${slot.name} installer`}
              disabled={disabled}
              onClick={() => onRemove(slot.id)}
            >
              <Trash2 size={15} aria-hidden="true" />
            </button>
          </div>
          {entry.status === 'uploading' && (
            <div className="admin-progress-bar" role="progressbar" aria-valuenow={entry.progress ?? 0} aria-valuemin={0} aria-valuemax={100}>
              <div className="admin-progress-fill" style={{ width: `${entry.progress ?? 0}%` }} />
            </div>
          )}
          {entry.error && <p className="admin-slot-error">{entry.error}</p>}
          <button
            type="button"
            className="admin-replace-btn"
            disabled={disabled}
            onClick={() => inputRef.current?.click()}
          >
            Replace file
          </button>
        </div>
      )}
    </article>
  );
}

export default function AdminPage({ onBack }) {
  const headingRef = useRef(null);
  const [unlocked, setUnlocked] = useState(() => {
    try {
      return window.sessionStorage.getItem(SESSION_UNLOCK_KEY) === '1';
    } catch {
      return false;
    }
  });
  const [secretInput, setSecretInput] = useState('');
  const [authError, setAuthError] = useState('');
  const [repo, setRepo] = useState(DEFAULT_REPO);
  const [token, setToken] = useState('');
  const [tag, setTag] = useState(`v${appVersion}`);
  const [branch, setBranch] = useState('main');
  const [title, setTitle] = useState(`Focus Desktop v${appVersion}`);
  const [notes, setNotes] = useState(
    `## Focus v${appVersion}\n\n- macOS Disk Image (.dmg)\n- Windows x64 Installer (.exe)\n- Linux x64 Portable Archive (.zip)`
  );
  const [isDraft, setIsDraft] = useState(true);
  const [isPrerelease, setIsPrerelease] = useState(false);
  const [uploads, setUploads] = useState({});
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState(null);
  const [releaseUrl, setReleaseUrl] = useState('');

  useEffect(() => {
    const previousTitle = document.title;
    document.title = 'Release Admin · Focus';
    headingRef.current?.focus();
    return () => {
      document.title = previousTitle;
    };
  }, [unlocked]);

  const selectedEntries = useMemo(
    () => PLATFORM_SLOTS.map((slot) => ({ slot, entry: uploads[slot.id] })).filter((item) => item.entry),
    [uploads]
  );

  function handleSelect(platformId, file) {
    setMessage(null);
    setReleaseUrl('');
    setUploads((prev) => ({
      ...prev,
      [platformId]: { file, status: 'ready', progress: 0, error: '' },
    }));
  }

  function handleRemove(platformId) {
    setUploads((prev) => {
      const next = { ...prev };
      delete next[platformId];
      return next;
    });
  }

  async function findOrCreateRelease({ cleanRepo, cleanTag, headers }) {
    const tagRes = await fetch(
      `https://api.github.com/repos/${cleanRepo}/releases/tags/${encodeURIComponent(cleanTag)}`,
      { headers }
    );

    if (tagRes.status === 401 || tagRes.status === 403) {
      const errData = await tagRes.json().catch(() => ({}));
      throw new Error(errData.message || 'GitHub authentication failed. Check your Personal Access Token permissions.');
    }

    let release = null;
    if (tagRes.ok) {
      release = await tagRes.json();
    } else if (tagRes.status === 404) {
      // Also check draft releases since /releases/tags/{tag} omits drafts
      const listRes = await fetch(`https://api.github.com/repos/${cleanRepo}/releases?per_page=30`, { headers });
      if (listRes.status === 401 || listRes.status === 403) {
        const errData = await listRes.json().catch(() => ({}));
        throw new Error(errData.message || 'GitHub authentication failed. Check your Personal Access Token.');
      }
      if (listRes.ok) {
        const releases = await listRes.json();
        release = Array.isArray(releases)
          ? releases.find((item) => item.tag_name === cleanTag) || null
          : null;
      }
    }

    if (release) {
      const patchRes = await fetch(`https://api.github.com/repos/${cleanRepo}/releases/${release.id}`, {
        method: 'PATCH',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          name: title.trim() || cleanTag,
          body: notes,
          draft: isDraft,
          prerelease: isPrerelease,
        }),
      });
      if (patchRes.ok) {
        release = await patchRes.json();
      }
      return release;
    }

    const createRes = await fetch(`https://api.github.com/repos/${cleanRepo}/releases`, {
      method: 'POST',
      headers: { ...headers, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        tag_name: cleanTag,
        target_commitish: branch.trim() || 'main',
        name: title.trim() || cleanTag,
        body: notes,
        draft: isDraft,
        prerelease: isPrerelease,
      }),
    });
    if (!createRes.ok) {
      const errData = await createRes.json().catch(() => ({}));
      throw new Error(errData.message || `Failed to create release (HTTP ${createRes.status}).`);
    }
    return createRes.json();
  }

  async function handlePublish(event) {
    event.preventDefault();
    setMessage(null);
    setReleaseUrl('');

    const cleanRepo = repo.trim().replace(/^https?:\/\/github\.com\//, '').replace(/\/$/, '');
    const cleanTag = tag.trim();
    if (!/^[^/\s]+\/[^/\s]+$/.test(cleanRepo)) {
      setMessage({ type: 'error', text: 'Enter a valid GitHub repository in owner/repo format.' });
      return;
    }
    if (!cleanTag || !VALID_TAG_RE.test(cleanTag)) {
      setMessage({ type: 'error', text: 'Enter a valid Git release tag with no spaces (e.g. v1.0.0).' });
      return;
    }
    if (!token.trim()) {
      setMessage({ type: 'error', text: 'Enter a GitHub personal access token with Contents read/write permission.' });
      return;
    }
    if (!selectedEntries.length) {
      setMessage({ type: 'error', text: 'Select at least one macOS, Windows, or Linux installer to upload.' });
      return;
    }

    const headers = {
      Authorization: `Bearer ${token.trim()}`,
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': '2022-11-28',
    };

    setBusy(true);
    try {
      const release = await findOrCreateRelease({ cleanRepo, cleanTag, headers });
      const uploadBase = release.upload_url.replace(/\{.*$/, '');
      const existingAssets = Array.isArray(release.assets) ? release.assets : [];

      const duplicateNames = selectedEntries
        .filter(({ entry }) => existingAssets.some((asset) => asset.name === entry.file.name))
        .map(({ entry }) => entry.file.name);

      if (duplicateNames.length) {
        const confirmed = window.confirm(
          `The following asset(s) already exist on ${cleanTag}:\n\n${duplicateNames.join('\n')}\n\nReplace them with the newly selected files?`
        );
        if (!confirmed) {
          setMessage({ type: 'error', text: 'Upload cancelled. Existing release assets were kept unchanged.' });
          setBusy(false);
          return;
        }
      }

      for (const { slot, entry } of selectedEntries) {
        setUploads((prev) => ({
          ...prev,
          [slot.id]: { ...prev[slot.id], status: 'uploading', progress: 0, error: '' },
        }));

        const duplicate = existingAssets.find((asset) => asset.name === entry.file.name);
        if (duplicate) {
          const deleteRes = await fetch(`https://api.github.com/repos/${cleanRepo}/releases/assets/${duplicate.id}`, {
            method: 'DELETE',
            headers,
          });
          if (!deleteRes.ok && deleteRes.status !== 404) {
            const errData = await deleteRes.json().catch(() => ({}));
            const errMsg = errData.message || `Failed to replace existing asset (HTTP ${deleteRes.status}).`;
            setUploads((prev) => ({
              ...prev,
              [slot.id]: { ...prev[slot.id], status: 'error', error: errMsg },
            }));
            throw new Error(`${slot.name}: ${errMsg}`);
          }
        }

        try {
          await uploadAssetWithProgress({
            url: `${uploadBase}?name=${encodeURIComponent(entry.file.name)}`,
            file: entry.file,
            token: token.trim(),
            onProgress: (percent) => {
              setUploads((prev) => ({
                ...prev,
                [slot.id]: { ...prev[slot.id], progress: percent },
              }));
            },
          });
        } catch (uploadErr) {
          const errMsg = uploadErr instanceof Error ? uploadErr.message : 'Upload failed.';
          setUploads((prev) => ({
            ...prev,
            [slot.id]: { ...prev[slot.id], status: 'error', error: errMsg },
          }));
          throw new Error(`${slot.name}: ${errMsg}`);
        }

        setUploads((prev) => ({
          ...prev,
          [slot.id]: { ...prev[slot.id], status: 'uploaded', progress: 100, error: '' },
        }));
      }

      setReleaseUrl(release.html_url || '');
      setMessage({
        type: 'success',
        text: `Published ${selectedEntries.length} installer(s) to ${cleanRepo} (${cleanTag}).`,
      });
    } catch (err) {
      setMessage({
        type: 'error',
        text: err instanceof Error ? err.message : 'Unable to upload release assets.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function handleUnlock(event) {
    event.preventDefault();
    try {
      const ok = await verifyAdminKey(secretInput.trim());
      if (ok) {
        setUnlocked(true);
        setAuthError('');
        setSecretInput('');
        try {
          window.sessionStorage.setItem(SESSION_UNLOCK_KEY, '1');
        } catch {
          // ignore storage errors
        }
        return;
      }
      setAuthError('Invalid secret key. Please try again.');
    } catch (err) {
      setAuthError(err instanceof Error ? err.message : 'Unable to verify secret key.');
    }
  }

  function handleLock() {
    setUnlocked(false);
    setSecretInput('');
    setAuthError('');
    try {
      window.sessionStorage.removeItem(SESSION_UNLOCK_KEY);
    } catch {
      // ignore storage errors
    }
  }

  if (!unlocked) {
    return (
      <div className="admin-page">
        <header className="site-header">
          <div className="wrap header-content">
            <a className="brand" href="#top" onClick={(e) => { e.preventDefault(); onBack(); }}>
              <img src="./focus-logo.svg" alt="" width="30" height="30" /> Focus
            </a>
            <span className="admin-header-badge">
              <Lock size={13} aria-hidden="true" /> Release Admin
            </span>
            <button type="button" className="admin-back-btn" onClick={onBack}>
              <ArrowLeft size={16} aria-hidden="true" /> Back to site
            </button>
          </div>
        </header>

        <main className="wrap admin-lock-main">
          <form className="admin-lock-card" onSubmit={handleUnlock} noValidate>
            <div className="admin-lock-icon" aria-hidden="true">
              <KeyRound size={24} />
            </div>
            <h1 ref={headingRef} tabIndex={-1}>Admin Access</h1>
            <p className="section-copy">Enter the secret key to access the release uploader.</p>
            <label className="admin-field admin-lock-field">
              <span>Secret Key</span>
              <input
                type="password"
                value={secretInput}
                onChange={(e) => {
                  setSecretInput(e.target.value);
                  if (authError) setAuthError('');
                }}
                placeholder="Enter secret key"
                autoComplete="off"
                required
              />
            </label>
            {authError && (
              <div className="admin-alert admin-alert-error" role="alert">
                <AlertCircle size={16} aria-hidden="true" />
                <p>{authError}</p>
              </div>
            )}
            <button type="submit" className="admin-submit-btn admin-lock-submit">
              <Lock size={16} aria-hidden="true" /> Unlock Admin
            </button>
          </form>
        </main>
      </div>
    );
  }

  return (
    <div className="admin-page">
      <header className="site-header">
        <div className="wrap header-content">
          <a className="brand" href="#top" onClick={(e) => { e.preventDefault(); onBack(); }}>
            <img src="./focus-logo.svg" alt="" width="30" height="30" /> Focus
          </a>
          <span className="admin-header-badge">
            <Lock size={13} aria-hidden="true" /> Release Admin
          </span>
          <div className="admin-header-btns">
            <button type="button" className="admin-back-btn" onClick={handleLock}>
              <Lock size={15} aria-hidden="true" /> Lock
            </button>
            <button type="button" className="admin-back-btn" onClick={onBack}>
              <ArrowLeft size={16} aria-hidden="true" /> Back to site
            </button>
          </div>
        </div>
      </header>

      <main className="wrap admin-main">
        <div className="admin-intro">
          <span className="guide-badge">
            <UploadCloud size={14} aria-hidden="true" /> Git Release Manager
          </span>
          <h1 ref={headingRef} tabIndex={-1}>Upload <span>Release Installers</span></h1>
          <p className="section-copy">
            Attach macOS, Windows, and Linux builds and publish or update them directly on a GitHub Release.
          </p>
        </div>

        <form className="admin-form" onSubmit={handlePublish} noValidate>
          <section className="admin-panel" aria-labelledby="git-auth-title">
            <div className="admin-panel-head">
              <h2 id="git-auth-title">Git Repository &amp; Authentication</h2>
              <span className="admin-security-note">
                <KeyRound size={14} aria-hidden="true" /> Token stays in memory only — never stored
              </span>
            </div>
            <div className="admin-grid-2">
              <label className="admin-field">
                <span>GitHub Repository</span>
                <input
                  type="text"
                  value={repo}
                  onChange={(e) => setRepo(e.target.value)}
                  placeholder="owner/repo"
                  disabled={busy}
                  required
                />
              </label>
              <label className="admin-field">
                <span>Personal Access Token</span>
                <input
                  type="password"
                  value={token}
                  onChange={(e) => setToken(e.target.value)}
                  placeholder="ghp_... or github_pat_..."
                  autoComplete="off"
                  disabled={busy}
                  required
                />
              </label>
            </div>
          </section>

          <section className="admin-panel" aria-labelledby="release-details-title">
            <div className="admin-panel-head">
              <h2 id="release-details-title">Release Details</h2>
            </div>
            <div className="admin-grid-3">
              <label className="admin-field">
                <span>Tag / Version</span>
                <input
                  type="text"
                  value={tag}
                  onChange={(e) => setTag(e.target.value)}
                  placeholder="v1.0.0"
                  disabled={busy}
                  required
                />
              </label>
              <label className="admin-field">
                <span>Release Title</span>
                <input
                  type="text"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                  placeholder="Focus Desktop v1.0.0"
                  disabled={busy}
                />
              </label>
              <label className="admin-field">
                <span>Target Branch</span>
                <input
                  type="text"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  placeholder="main"
                  disabled={busy}
                />
              </label>
            </div>
            <label className="admin-field admin-notes-field">
              <span className="admin-field-label-row">
                <span>Release Notes (Markdown)</span>
                <small>{notes.length} chars</small>
              </span>
              <textarea
                rows={4}
                value={notes}
                onChange={(e) => setNotes(e.target.value)}
                disabled={busy}
              />
            </label>
            <div className="admin-checkbox-row">
              <label className="admin-checkbox">
                <input
                  type="checkbox"
                  checked={isDraft}
                  onChange={(e) => setIsDraft(e.target.checked)}
                  disabled={busy}
                />
                <span>Save as draft release</span>
              </label>
              <label className="admin-checkbox">
                <input
                  type="checkbox"
                  checked={isPrerelease}
                  onChange={(e) => setIsPrerelease(e.target.checked)}
                  disabled={busy}
                />
                <span>Mark as pre-release</span>
              </label>
            </div>
          </section>

          <section className="admin-panel" aria-labelledby="installers-title">
            <div className="admin-panel-head">
              <h2 id="installers-title">Platform Installers</h2>
              <span className="admin-count">{selectedEntries.length} / 3 selected · upload any 1 or more</span>
            </div>
            <div className="admin-upload-grid">
              {PLATFORM_SLOTS.map((slot) => (
                <UploadSlot
                  key={slot.id}
                  slot={slot}
                  entry={uploads[slot.id]}
                  onSelect={handleSelect}
                  onRemove={handleRemove}
                  disabled={busy}
                />
              ))}
            </div>
          </section>

          {message && (
            <div className={`admin-alert admin-alert-${message.type}`} role="status">
              {message.type === 'success' ? (
                <CheckCircle2 size={18} aria-hidden="true" />
              ) : (
                <AlertCircle size={18} aria-hidden="true" />
              )}
              <div>
                <p>{message.text}</p>
                {releaseUrl && (
                  <a href={releaseUrl} target="_blank" rel="noopener noreferrer">
                    Open created release ↗
                  </a>
                )}
              </div>
            </div>
          )}

          <div className="admin-submit-bar">
            <button type="submit" className="admin-submit-btn" disabled={busy}>
              {busy ? <Loader2 size={18} className="spin" aria-hidden="true" /> : <UploadCloud size={18} aria-hidden="true" />}
              {busy
                ? 'Uploading to Git Release…'
                : selectedEntries.length === 1
                  ? `Upload ${selectedEntries[0].slot.name} Installer`
                  : selectedEntries.length > 1
                    ? `Upload ${selectedEntries.length} Installers`
                    : 'Publish Release & Upload Installers'}
            </button>
          </div>
        </form>
      </main>
    </div>
  );
}
