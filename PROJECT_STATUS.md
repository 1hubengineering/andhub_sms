# Project status

## P7-01 · Theme and startup

This development branch starts from the archived beta 1034 Android source. The main toolbar switches between light and dark appearance, and Android stores the choice locally. The native launch screen and Flutter startup use the same mark as the launcher icon. Home waits for the first conversation query before showing its empty or populated state. The old Home overflow is gone. The contact names control is available in the inbox, and SMS notification permission is available in Settings.

Flutter analysis and 38 tests passed. Android release assembly and lint passed. On a disposable Android 15 emulator, the secondary SMS inbox loaded a synthetic message and both theme choices survived process restarts. The emulator build used a disposable test certificate.

## P9-03 · Public project site

GitHub Pages serves the homepage, documentation, release notes, and downloads and resources. Browser checks confirmed navigation, rendering, and the public logo download at 320, 390, and 1440 pixels. The site has no beta APK. The project owner controls beta distribution.
