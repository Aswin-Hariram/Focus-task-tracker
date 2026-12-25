const repository = 'https://github.com/Aswin-Hariram/Focus-task-tracker';

export const appVersion = __FOCUS_VERSION__;
export const source = {
  repository,
  docs: `${repository}/blob/main/README.md`,
  releases: `${repository}/commits/main/`,
};

export const platforms = [
  {
    id: 'mac',
    name: 'macOS',
    distribution: 'Disk image · DMG',
    requirements: 'Use a Mac with the architecture supported by the installer.',
    download: { label: 'Download DMG', ...__FOCUS_DOWNLOADS__.mac },
    steps: [
      { title: 'Mount the disk image', icon: 'disk', detail: 'Open the downloaded Focus DMG in Finder.' },
      {
        title: 'Install Focus in Applications',
        icon: 'package',
        detail: 'Double-click Install Focus.app on the mounted disk image and follow the prompts. The installer places Focus.app in your Applications folder.',
      },
      {
        title: 'Open Focus from Applications',
        icon: 'finder',
        detail: 'Eject the disk image, then open Finder → Applications → Focus.',
      },
    ],
  },
  {
    id: 'windows',
    name: 'Windows',
    distribution: 'x64 installer · EXE',
    requirements: '64-bit Windows and the Microsoft Visual C++ Redistributable (x64). The installer bundles Java.',
    download: { label: 'Download EXE', ...__FOCUS_DOWNLOADS__.windows },
    steps: [
      { title: 'Run the installer', icon: 'package', detail: 'Open the downloaded Focus EXE and follow the installation prompts.' },
      { title: 'Launch Focus', icon: 'windows', detail: 'Open Focus from the Start menu and wait for the local app to start.' },
    ],
  },
  {
    id: 'linux',
    name: 'Linux',
    distribution: 'x64 portable package · ZIP',
    requirements: '64-bit Linux with glibc and Java 17 or later.',
    download: { label: 'Download Linux ZIP', ...__FOCUS_DOWNLOADS__.linux },
    steps: [
      { title: 'Extract the package', icon: 'archive', detail: 'Extract the ZIP to a writable folder. It contains the application JAR in lib/ and launch scripts in bin/.' },
      { title: 'Start Focus', icon: 'terminal', detail: 'Open a terminal in the extracted Focus folder. Leave the terminal open while using Focus.', command: 'bash bin/focus run' },
    ],
  },
];
