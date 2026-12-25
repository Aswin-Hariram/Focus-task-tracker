# Focus download site

Run the React site locally with Node.js 20.19+ or 22.12+.

```sh
npm ci
npm run dev
```

Run `npm run build` to generate the static site in `dist/`. Run
`npm run preview` to serve that build locally. Publish the contents of `dist/`
to any static host. The site uses relative asset paths and works under a subdirectory.

## Page details

- The page introduces Focus, displays real light-theme screenshots, and links to the platform downloads and setup guide.
- The shadcn carousel covers Dashboard, Daily Board, Progress Timeline, and Analytics. It advances every three seconds and pauses on hover or keyboard focus. The arrows appear on hover or focus and stay visible on touch screens. Autoplay respects the system’s reduced-motion preference.
- Download cards use the Apple and Windows logos and the Linux Tux mascot. Setup instructions show how to install Focus and open it at `http://localhost:8484` on the user's computer.

## Uninstall Focus on macOS

Open the Focus menu bar menu, select **Uninstall Focus…**, and confirm.
Focus stops its background services and moves the app to Trash. Your tasks,
files, and database remain on the Mac.

## Serve downloads with the frontend

Stage these files in `public/downloads/` before running `npm run build`.

| Platform | File |
| --- | --- |
| macOS | `Focus-1.0.0.dmg` |
| Windows x64 | `Focus-1.0.0-windows-x64.exe` |
| Linux x64 | `Focus-1.0.0-linux-x64.zip` |

Vite copies the installers to `dist/downloads/`. Publish the full `dist/`
directory, including `downloads/`, so the same static server serves the page and
installer files. The site shows “Package unavailable” for installers missing at
build time. Staged installers and generated output are ignored by Git.

From the repository root, build the packages as follows:

- On macOS, run `./packaging/package-macos.sh` and copy
  `bin/mac/Focus-1.0.0.dmg` to `download-site/public/downloads/`.
- On Windows x64, run `packaging/package-windows.ps1` with Maven, a Java 17 JDK,
  and WiX 3 on PATH. The **Build Focus Windows installer** GitHub Actions
  workflow also builds and uploads the EXE.
- Run `bash packaging/package-linux.sh` with Maven, a Java 17 JDK, and Zip.
  The Linux archive includes the executable JAR in `Focus/lib/` and the
  launcher in `Focus/bin/`.

To build the Windows installer on macOS or Linux, install MakeNSIS and
extract a Windows x64 Java 17 runtime. Then run from the repository root:

```sh
bash packaging/package-windows-nsis.sh /path/to/windows-java-runtime
```

The EXE bundles the runtime and installs Focus for the current Windows user.
Use a redistributable runtime and keep its license files in the extracted directory.
