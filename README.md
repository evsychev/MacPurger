<img src="assets/MacPurger.png" alt="" width="96">

# MacPurger

[![Latest release](https://img.shields.io/github/v/release/evsychev/MacPurger?label=Release)](https://github.com/evsychev/MacPurger/releases/latest)
[![DMG downloads](https://img.shields.io/github/downloads/evsychev/MacPurger/latest/MacPurger-1.2.0-arm64.dmg?label=DMG%20downloads&displayAssetName=false)](https://github.com/evsychev/MacPurger/releases)
![macOS 15 or later](https://img.shields.io/badge/macOS-15%2B-24292f?logo=apple)
[![Proprietary license](https://img.shields.io/badge/License-Proprietary-686d76)](LICENSE)

Find old downloads, temporary files, archived logs and exact duplicates on your Mac. Review each file’s location, size and reason for inclusion before deciding what to move to the Trash. Scans run locally.

[![Download MacPurger for macOS](https://img.shields.io/badge/Download_MacPurger_for_macOS-147CE5?style=for-the-badge&logo=apple&logoColor=white)](https://github.com/evsychev/MacPurger/releases/download/v1.2.0/MacPurger-1.2.0-arm64.dmg)

**Apple silicon · macOS 15+ · 53 MiB** · [Latest release](https://github.com/evsychev/MacPurger/releases/latest) · [SHA-256 checksums](https://github.com/evsychev/MacPurger/releases/latest/download/SHA256SUMS.txt) · [EULA](legal/EULA.txt)

> [!IMPORTANT]
> This build uses an ad hoc signature and has not been notarized by Apple. macOS may block it from opening. Keep your security settings enabled.

![MacPurger in light and dark mode with the Russian interface](assets/themes.png)

[Install](#install) · [Run a scan](#run-a-scan) · [Review results](#review-results) · [Fix access problems](#fix-access-problems) · [Cleanup rules](#cleanup-rules) · [Get help](#get-help)

## Install

1. Check **Apple menu → About This Mac**. You need an Apple M-series chip and macOS 15 (Sequoia) or later. The download includes the BellSoft Liberica runtime, so you don't need to install Java.
2. Read the [end-user license agreement](legal/EULA.txt). Download the DMG from [Releases](https://github.com/evsychev/MacPurger/releases/latest).
3. To verify the download, save **SHA256SUMS.txt**, **EULA.txt** and the **DMG** from the same release in one folder. Open Terminal in that folder and run `shasum -a 256 -c SHA256SUMS.txt`. Both files should report `OK`. If either check fails, stop and download the files again.
4. Open the disk image, drag **MacPurger** to **Applications**, eject the image and launch the app from Applications.

> [!WARNING]
> Back up important files and check every selection. Avoid selecting entire folders of results without review. Files inside document packages can be part of a larger document. For duplicates, make sure the copy you keep is in a permanent location outside any cache or temporary directory.

## Run a scan

- **Default Folders** checks Downloads, logs, selected caches, temporary files, and user launch agents. Set **Minimum age (days)** and click **Analyze**.
- **Custom Folders** scans locations you choose. Click **Add Folder**, select a folder, then click **Analyze**. To stop scanning a location, open **Folders** and choose **Remove Folder from List**. The folder stays on disk.

Both panels use the same rules, exclusions and minimum age. Only the starting folders differ. If you select your home folder, for example, MacPurger applies the Downloads rules inside `~/Downloads` just as it does in **Default Folders**. Duplicate detection compares files within the current scan, so changing the set of folders can change which copies appear.

Each panel starts a scan only when you click **Analyze**. The progress area shows the current path for each worker. MacPurger uses the permissions of your macOS account and scans accessible subfolders recursively. Overlapping scan roots produce one result per path.

## Review results

1. Click **File** or **Size** to sort the table. Click again to reverse the order. The initial sort puts the largest files first.
2. Read **Reason** and check the folder path. Hover over the reason for an exact duplicate to see which copy MacPurger plans to keep.
3. Review the checkboxes. Some items are checked by default. The checkbox in the header selects or clears every result in that panel, including items that initially required manual selection.
4. Compare the total and selected file counts and sizes below the table. Click **Move to Trash**, check the confirmation, and confirm the move.

Right-click a row to act on just that file, regardless of which checkboxes are selected.

| Command | What it does |
|---|---|
| **Open in Finder** | Shows the file in Finder. For a broken link, MacPurger can open its containing folder. |
| **Move to Trash** | Asks you to confirm the move for that file. |
| **Add to Exclusions** | Hides the path in both panels and skips it in future scans. |

Use **Exclude Selected** to exclude several checked files at once. To include a path again, open **Exclusions**, choose **Remove from Exclusions**, and run another scan.

### Recover files or free disk space

To recover a file, open the Trash in Finder, select the file, and choose **Put Back** if available. You can also drag it to a folder.

**Empty Trash permanently deletes everything in your Mac’s Trash**, including items moved there by other apps. Review the contents in Finder first. The red **Empty Trash** button asks for confirmation. macOS may ask for permission to control Finder.

## Fix access problems

Open **Skipped** to see which paths MacPurger could not process and why. If a file changed or disappeared after the scan, run **Analyze** again to refresh the results.

For **Access denied** entries, use the access prompt after scanning or select entries in **Skipped** and click **Request Access**.

1. Select an entry and click **Choose Folder**.
2. In the macOS picker, choose that folder or a parent folder containing several requested locations. Click **Open** to grant access. One choice covers all listed locations inside that folder.
3. Close the prompt and click **Analyze** again.

If access is still denied, use **Access Settings** to review MacPurger’s permissions. Reading protected items in the Trash may require **Full Disk Access** to display the item count and total size.

## Cleanup rules

The default age threshold is **30 days** since the last modification. You can set it to any value from 1 to 3,650 days. It applies to the age-based rules in both panels.

| Location | Age-based candidates |
|---|---|
| Downloads | Files ending in `.dmg`, `.pkg`, or `.zip` under `~/Downloads`. |
| Logs | Rotated logs such as `*.log.1`, `*.log.1.gz`, and `*.log.gz` under `~/Library/Logs`. Dated archives may use `name.YYYY-MM-DD.log.gz` or `name.log.YYYY-MM-DD.gz`. The date in the name must also be valid and at least as old as the cutoff date. |
| Diagnostic reports | Files ending in `.ips`, `.crash`, `.spin`, `.diag`, `.dpsub`, or `.its` under `~/Library/Logs/DiagnosticReports`. |
| Caches | MacPurger’s own files in `~/Library/Caches/com.macpurger.cleaner`, Firefox thumbnail PNGs with a 32-character hexadecimal name, and eligible Homebrew downloads. |
| User temporary directory | Files ending in `.tmp` or `.temp` in the current user’s macOS temporary directory. |
| Other eligible folders | Files ending in `.tmp` or `.part` and rotated logs. |

Downloads, Homebrew files, dated log archives, Firefox thumbnails, user temporary files, and reports ending in `.spin`, `.diag`, `.dpsub`, or `.its` start unchecked in both panels.

### Additional checks in both panels

These checks run independently of the age threshold. Their results start unchecked.

| Reason | How MacPurger decides |
|---|---|
| **Exact duplicate** | Compares nonempty files of equal size using SHA-256. Hard links count as one file. MacPurger keeps one copy out of the cleanup list and checks both files again before moving a duplicate. |
| **Broken symbolic link** | Checks whether the target is missing. Only the link itself goes to the Trash. This operation uses the system `trash` command and requires macOS 15 or later. |
| **Launch agent with a missing executable** | When the scan includes `~/Library/LaunchAgents`, MacPurger checks its `.plist` files for an absolute path to a missing program. It checks the target again before moving the file. |

Matching names, sizes, or modification dates alone do not establish that two files are duplicates. Free pages inside a SQLite database are not a reason to remove the database.

### Homebrew downloads

MacPurger checks completed downloads with a Homebrew hash in the name under `~/Library/Caches/Homebrew/downloads` or `$HOMEBREW_CACHE/downloads`. A file qualifies if it has no cache links or if Homebrew lists all its links in `brew cleanup --dry-run`. MacPurger repeats the check before moving selected downloads. Installed packages stay in place.

### Paths and safeguards

The scanner skips excluded folders and their contents. It does not follow symbolic links into other directories. It skips app bundles, Photos libraries, `.git` directories, `.backupbundle` and `.sparsebundle` packages, user Application Support, Containers, Group Containers, Xcode archives, and CoreSimulator data.

Before moving a file, MacPurger checks the allowed location, exclusions, file identity, size, modification time, and applicable rule. If a check fails or macOS refuses the move, review **Skipped**.

## Preferences and help

Use the toolbar to switch between light and dark themes or select a language. On first launch, MacPurger uses your system language when supported. It falls back to English if your system language or a previously saved language is unavailable.

The 11 available languages are English, Simplified Chinese, Hindi, Spanish, Arabic, French, Bengali, Portuguese, Indonesian, Russian, and German.

MacPurger stores your language, theme, minimum age, folders, exclusions, window size and position, window mode, divider position, and table sort orders locally in `~/Library/Application Support/MacPurger/settings.properties`.

If the minimum age is invalid, MacPurger restores the 30-day default and keeps readable preferences. When it detects damaged settings that need repair, it saves the original as `settings-*.bak` in the same folder before writing the repaired file. If exclusions may be missing, MacPurger asks you to review the recovered list before moving files to the Trash. Cancel and add any missing exclusions before continuing.

Use **Window** for window controls. **Help → MacPurger Help** opens this guide. **Help** also provides access to browser data settings and guidance on Spotlight indexing and login items.

## Get help

[Report an issue](https://github.com/evsychev/MacPurger/issues) with your macOS version, MacPurger version and steps to reproduce the problem. Reports are public. Remove personal file names, paths and other private details from screenshots or logs before posting.

## License

MacPurger is proprietary. The [project license](LICENSE) covers the original source code, artwork and documentation. Earlier grants, including MIT permissions for earlier copies, remain unaffected. Please arrange written permission before submitting code, translations or artwork.

The [end-user license agreement](legal/EULA.txt) covers direct downloads. Mac App Store copies are governed by the applicable store license. Third-party software retains its [own licenses and notices](legal/THIRD-PARTY-NOTICES.txt). In the installed app, choose **Help → Licenses** to view the bundled documents offline.
