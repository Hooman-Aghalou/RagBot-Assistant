RagBot Assistant backup
=======================

The assistant/ folder is a snapshot of the checkout at main commit
e1d7a2cc8acac9dfee3cd975e1736cedf0294640, plus the existing untracked
and ignored files outside the three exclusions below. It includes
assistant/local/evidence/, assistant/.env, assistant/.agents/,
assistant/ASR_README_service.md, and assistant/local/ragbot-baseline/.

Excluded directories
--------------------

assistant/.git/ (8.58 GiB in the previous full backup)
    Top-level Git metadata, object packs, reflogs, hooks, and local
    repository settings. The packs include a retired bulk-upload
    commit and a 0.93 GiB temporary pack. The current tracked source
    and shared history can be recovered from
    https://github.com/Hooman1996/RagBot-Assistant.git at the commit
    above. This ZIP's assistant/ folder has no top-level Git metadata.

assistant/local/toolchain/ (9.63 GiB in the previous full backup)
    Installed and downloaded development tools and their caches,
    including the Android SDK and emulator system image, Gradle
    distribution and caches, Ghidra, Chromium and test browsers,
    JDK, Node.js, REA, JADX, Apktool, and offline installers.

assistant/local/scratch/ (4.05 GiB in the previous full backup)
    Temporary downloads, installers, logs, test and rehearsal
    outputs, and local runtime files. The largest groups in the
    previous backup were p1a02/ (2.29 GiB, including a 1.62 GiB Android
    system-image ZIP) and replica-foundation/ (1.05 GiB). Anything
    kept only under local/scratch/ requires the earlier full backup
    or another copy of that directory.

The earlier full backup also has the omitted files that existed when
it was created. ZIP extraction tools vary in how they restore Unix
permissions and symlinks. The ZIP stores symlinks as links.
