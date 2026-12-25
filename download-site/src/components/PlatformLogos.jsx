import React from 'react';

export function MacOSLogo({ className = '', size = 26, ...props }) {
  const id = React.useId();
  const bgId = `macos-bg-${id}`;
  const faceId = `macos-face-${id}`;
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 64 64"
      width={size}
      height={size}
      className={className}
      aria-hidden="true"
      {...props}
    >
      <defs>
        <linearGradient id={bgId} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#00cfff" />
          <stop offset="100%" stopColor="#0095ff" />
        </linearGradient>
        <linearGradient id={faceId} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#ffffff" />
          <stop offset="100%" stopColor="#e5f5ff" />
        </linearGradient>
      </defs>
      {/* Blue rounded square */}
      <rect width="64" height="64" rx="15" ry="15" fill={`url(#${bgId})`} />
      {/* White right-half Finder face with nose */}
      <path
        d="M40 5C34.5 5 31 10 29 19c-1.4 6.2-2.4 12.2-2.8 14.3-.2 1 .4 1.7 1.4 1.7h5.2c0 8 .4 16 4 21 2.2 3 5.2 3 8.2 3h2c7 0 11.5-5.5 11.5-15V19C58.5 10 52 5 44 5h-4z"
        fill={`url(#${faceId})`}
      />
      {/* Left & right pill eyes */}
      <rect x="16.8" y="18.8" width="3.8" height="7.4" rx="1.9" fill="#06080b" />
      <rect x="43.4" y="18.8" width="3.8" height="7.4" rx="1.9" fill="#06080b" />
      {/* Smile */}
      <path
        d="M14.5 42.8C22 51.2 42 51.2 49.5 42.8"
        fill="none"
        stroke="#06080b"
        strokeWidth="3.2"
        strokeLinecap="round"
      />
    </svg>
  );
}

export function WindowsLogo({ className = '', size = 24, ...props }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 24 24"
      width={size}
      height={size}
      className={className}
      aria-hidden="true"
      {...props}
    >
      <path fill="#0078D4" d="M2 2h9.5v9.5H2zM12.5 2H22v9.5h-9.5zM2 12.5h9.5V22H2zM12.5 12.5H22V22h-9.5z" />
    </svg>
  );
}

export function LinuxLogo({ className = '', size = 26, ...props }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 64 64"
      width={size}
      height={size}
      className={className}
      aria-hidden="true"
      {...props}
    >
      {/* Feet (back) */}
      <ellipse cx="20" cy="56" rx="10" ry="5" fill="#f5a623" stroke="#d07c00" strokeWidth="1.5" />
      <ellipse cx="44" cy="56" rx="10" ry="5" fill="#f5a623" stroke="#d07c00" strokeWidth="1.5" />
      {/* Body */}
      <path
        d="M32 6c-8.5 0-13.5 6.8-13.5 15.2 0 4.5-1.2 6.8-3.8 11.2C11.4 38 9 43.2 9.5 48.2c.5 5.2 5.4 8.3 13 8.8h19c7.6-.5 12.5-3.6 13-8.8.5-5-1.9-10.2-5.2-15.8-2.6-4.4-3.8-6.7-3.8-11.2C45.5 12.8 40.5 6 32 6z"
        fill="#1e1e1e"
      />
      {/* Left & Right Flippers */}
      <path d="M16.5 29.5c-4.8 4.4-8.2 10.6-7.6 14.8.4 2.5 2.4 3 4.2 1.2 2.4-2.4 4.2-7.5 4.8-11.8z" fill="#2d2d2d" />
      <path d="M47.5 29.5c4.8 4.4 8.2 10.6 7.6 14.8-.4 2.5-2.4 3-4.2 1.2-2.4-2.4-4.2-7.5-4.8-11.8z" fill="#2d2d2d" />
      {/* White Belly */}
      <ellipse cx="32" cy="40.5" rx="13.5" ry="14" fill="#fafafa" />
      {/* Belly shading */}
      <path
        d="M21.5 46c2.5 4.8 6.4 7.6 10.5 7.6s8-2.8 10.5-7.6c-2.8 2.6-6.5 4.1-10.5 4.1s-7.7-1.5-10.5-4.1z"
        fill="#e6e6e6"
      />
      {/* Eyes */}
      <ellipse cx="26.2" cy="18.2" rx="4.2" ry="5.1" fill="#ffffff" />
      <ellipse cx="37.8" cy="18.2" rx="4.2" ry="5.1" fill="#ffffff" />
      <ellipse cx="27.2" cy="18.8" rx="2.1" ry="2.6" fill="#111111" />
      <ellipse cx="36.8" cy="18.8" rx="2.1" ry="2.6" fill="#111111" />
      <circle cx="27.9" cy="17.8" r="0.8" fill="#ffffff" />
      <circle cx="37.5" cy="17.8" r="0.8" fill="#ffffff" />
      {/* Beak */}
      <path
        d="M23.5 24.4c0-2.6 4.2-4.2 8.5-4.2s8.5 1.6 8.5 4.2c0 2.8-5.1 6-8.5 6s-8.5-3.2-8.5-6z"
        fill="#f7a600"
        stroke="#cf7a00"
        strokeWidth="1.2"
      />
      <path d="M25.5 25c2.2 1.2 4.3 1.7 6.5 1.7s4.3-.5 6.5-1.7" fill="none" stroke="#c87000" strokeWidth="1" />
      {/* Feet (front toes) */}
      <path
        d="M11 56.5c-.4-2.5 2.4-4.8 6.5-4.8 4.4 0 8.5 2.3 8.8 5.2.2 2-2.2 3.1-7.8 3.1-4.8 0-7.1-1.3-7.5-3.5z"
        fill="#f7a600"
        stroke="#cf7a00"
        strokeWidth="1.3"
      />
      <path
        d="M53 56.5c.4-2.5-2.4-4.8-6.5-4.8-4.4 0-8.5 2.3-8.8 5.2-.2 2 2.2 3.1 7.8 3.1 4.8 0 7.1-1.3 7.5-3.5z"
        fill="#f7a600"
        stroke="#cf7a00"
        strokeWidth="1.3"
      />
    </svg>
  );
}

export const platformLogos = {
  mac: MacOSLogo,
  windows: WindowsLogo,
  linux: LinuxLogo,
};
