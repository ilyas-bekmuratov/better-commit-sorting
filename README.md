# Better-Changelist

![Build](https://github.com/ilyas-bekmuratov/better-commit-sorting/workflows/Build/badge.svg)
[![Version](https://img.shields.io/jetbrains/plugin/v/30597.svg)](https://plugins.jetbrains.com/plugin/30597)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/30597.svg)](https://plugins.jetbrains.com/plugin/30597)

<!-- Plugin description -->
**Better-Changelist** is a time-saving version control plugin designed to automatically sort your messy Git changes into neatly organized, logical changelists. It is especially powerful for Unity developers who struggle with massive commits containing a mix of code, assets, and meta files.

**Key Features:**
* **Intelligent Auto-Sorting:** Automatically categorizes your modified files into designated changelists based on file extensions (e.g., Materials, Scripts, Prefabs, Scenes, Assembly).
* **Smart Meta File Grouping:** Keeps your `.meta` files tethered to their parent assets. If you modify `Player.prefab` and `Player.prefab.meta`, they are grouped together automatically.
* **ScriptableObject Detection:** Deep-scans `.asset` files to detect if they are ScriptableObjects (by checking for `MonoBehaviour:`) and isolates them into their own changelist for safer reviews.
* **Fully Customizable:** Don't like the default categories? Use the built-in settings panel to add, remove, or modify sorting rules and extensions to fit your exact workflow.
* **Catch-All:** Any files that don't match your rules are safely placed in an "Other Changes" changelist, ensuring nothing slips through the cracks.
* **Remove Unity Noise:** VCS menu > *Remove Unity Noise...* reads `git diff -U0` and sorts every change into noise (re-serialized materials and prefabs, growing TMP font atlases, importer-only `.meta` changes, Unity-extracted `.fbm` textures and legacy FBX materials) or real work, and flags `.meta` files whose GUID was regenerated in red. Noise is pre-checked; nothing is reverted or deleted until you confirm. Rules live in a JSON file you can edit without rebuilding (Settings > Tools > Changelist Sorter).
* **Git Ignore / Exclude Explorer:** VCS menu > *Git Ignore / Exclude Explorer...* lists `.gitignore` files, the local `.git/info/exclude`, skip-worktree / assume-unchanged files and tracked files that an ignore rule matches; add or remove patterns and set or clear skip-worktree from one place.

**How to use:**
Simply open your Commit tool window and press <kbd>Alt</kbd> + <kbd>S</kbd> (or find "Sort Changelists" in the VCS actions menu) to instantly organize your working tree.

**Custom noise rules:** In *Remove Unity Noise...*, click *Edit Rules...* > *Save Copy...*. The plugin saves its bundled rules to a JSON file and opens it in the editor; edit it, save, and press *Rescan*. To switch between rule sets, pick a different file under Settings > Tools > Changelist Sorter > *Unity noise rules file*. Clear that field to go back to the bundled rules.

<!-- Plugin description end -->

## Unity noise rules

The bundled rules (`src/main/resources/unity-noise-rules.json`) are a starting point. To change them:

1. VCS menu > *Remove Unity Noise...* > *Edit Rules...* > *Save Copy...* and pick where to save, e.g. `unity-noise-rules.json` in the repo or next to it.
2. The copy opens in the editor and the plugin now reads rules from it for this project. Edit, save, press *Rescan*.
3. To keep several rule sets (one per project, or a strict and a loose one), save more copies and switch between them in Settings > Tools > Changelist Sorter > *Unity noise rules file*. An empty field means the bundled rules.

Rules are tried top to bottom; the first rule that matches a file decides its verdict. Files that no rule matches count as real work. Each rule:

```json
{
  "id": "prefab-reserialized",
  "kind": "noise",
  "description": "Shown in the dialog as the reason",
  "status": ["modified"],
  "paths": ["**/*.prefab"],
  "allowReorder": true,
  "allowed": ["^\\s*m_Antialiasing: \\d+\\s*$"]
}
```

| Field | Meaning |
|-------|---------|
| `kind` | `noise` (pre-checked for revert/delete), `danger` (shown in red, pre-checked) or `keep` (real work, never pre-checked). Default `noise`. |
| `status` | Any of `modified`, `added`, `deleted`, `untracked`. Default `modified`. |
| `paths` | Globs on the repo-relative path, case-insensitive. `**` = any folders, `{a,b}` = either. Required. |
| `forbid` | Regexes; no changed line may match. |
| `whitespaceOnly` | `true`: the change only re-wraps lines or changes whitespace / line endings. |
| `allowReorder` | `true`: a line removed and added back unchanged (moved) is ignored. |
| `requireAny` | Regexes; at least one changed line must match. |
| `allowed` | Regexes; every changed line (removed or added) must match one. |
| `allowedAdded` | Extra regexes that only added lines may match. |
| `check` | File-system check for untracked files: `fbmFolder`, `legacyFbxMaterial` or `emptyFolderMeta`. |

Content checks run against `git diff -U0 HEAD`, so regexes see single changed lines without the leading `+`/`-`. In JSON, backslashes are doubled (`\\s`). If the file has an error, the plugin names the rule that is wrong and why.

To start a new kind of cleanup, copy a similar rule, give it a new `id`, change `paths` and the line patterns, and put it above any broader rule that would match the same files first.

## Installation

- Using the IDE built-in plugin system:

  <kbd>Settings/Preferences</kbd> > <kbd>Plugins</kbd> > <kbd>Marketplace</kbd> > <kbd>Search for "better-commit-sorting"</kbd> >
  <kbd>Install</kbd>

- Using JetBrains Marketplace:

  Go to [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/30597) and install it by clicking the <kbd>Install to ...</kbd> button in case your IDE is running.

  You can also download the [latest release](https://plugins.jetbrains.com/plugin/30597/versions) from JetBrains Marketplace and install it manually using
  <kbd>Settings/Preferences</kbd> > <kbd>Plugins</kbd> > <kbd>⚙️</kbd> > <kbd>Install plugin from disk...</kbd>

- Manually:

  Download the [latest release](https://github.com/ilyas-bekmuratov/better-commit-sorting/releases/latest) and install it manually using
  <kbd>Settings/Preferences</kbd> > <kbd>Plugins</kbd> > <kbd>⚙️</kbd> > <kbd>Install plugin from disk...</kbd>


---
Plugin based on the [IntelliJ Platform Plugin Template][template].

[template]: https://github.com/JetBrains/intellij-platform-plugin-template
