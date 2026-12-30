# SimSForce

IntelliJ IDEA plugin (Kotlin) for Salesforce development. User-facing features are described in [README.md](README.md); its file table says what each source file does.

**Keep this file current.** After any change that alters the commands, conventions, structure or gotchas below, update it in the same task. Record only what the code does not make obvious. Update README.md for anything users see, and SETUP.md when menus or status bar items change.

## Commands

On Windows use `.\gradlew.bat` in PowerShell, `./gradlew` in Git Bash.

| Command | Use |
|---|---|
| `./gradlew test buildPlugin --parallel` | All tests plus the zip, in one pass. The usual check before handing over |
| `./gradlew test --tests '*SfNewTest'` | One test class |
| `./gradlew runIde` | Test IDE with the plugin |
| `./gradlew verifyPlugin` | Compatibility check with released IDEs 262+. Not part of the usual check |
| `CERTIFICATE_CHAIN="$(cat ~/.simsforce-signing/chain.crt)" PRIVATE_KEY="$(cat ~/.simsforce-signing/private_encrypted.pem)" PRIVATE_KEY_PASSWORD="$(cat ~/.simsforce-signing/passphrase.txt)" ./gradlew signPlugin` | Sign the ZIP for Marketplace; run `verifyPluginSignature` as a separate command (Gradle rejects both in one invocation) |

- A full run takes 1 to 5 minutes, depending on free memory. Run it in the background.
- Do not run two Gradle test runs at once: they share one IDE sandbox in `.intellijPlatform`.
- "Cannot snapshot ... not a regular file" means OneDrive turned generated files into cloud placeholders. Delete the folder it names under `build/` and run again.
- `buildPlugin` can write the zip even when tests fail. Only hand over `build/distributions/SimSForce-<version>.zip` after `BUILD SUCCESSFUL`.
- The user installs that zip by hand (Settings > Plugins > Install Plugin from Disk).

## Structure

- `src/main/kotlin/com/simsforce/sftools`: features, one file each. `apex/`: Apex language, highlighting and navigation.
- `src/main/resources/META-INF/plugin.xml`: every action, widget and extension is registered here. `sftools-yaml.xml` holds what needs the YAML plugin.
- `src/test/kotlin`: one test class per feature, mostly `BasePlatformTestCase`.
- Git repository with remote `https://github.com/SmartMenSoftwares/SimSForceJetBrains.git` and no CI, so check remote history before overwriting or deleting. Commit as `smartmensalesforce <salesforce@smartmensoftwares.onmicrosoft.com>` (set locally in `.git/config`; history was rewritten to this identity).

### How Apex support works

`ApexLexer` (words and punctuation) -> `ApexOutline` (brackets, classes, members, variables, SOQL ranges) -> `ApexContextAnnotator` (colors that depend on context), `ApexResolver` (Go to Declaration) and `ApexCompletionContributor` (pattern-based completion).

- `ApexStandardLibrary` loads bundled standard-Apex stubs from `src/main/resources/standardApex/` for completion when the project has no `.sfdx/tools/*/StandardApexLibrary` stubs (so users do not need VS Code).

- The PSI tree is flat: one leaf per token, no expressions. Ask `ApexResolver.outline(file)`, which is cached per file, not the tree.
- "index" always means a token index in the outline; "offset" is a position in the text.
- The lexer keeps no state and classifies a word without context. Anything that depends on neighbors belongs in the annotator or outline.
- An Apex editor in a dialog needs an `ApexFile` behind it (`ApexTextField`). A plain `EditorTextField` gets only the lexer's colors.
- Apex ignores case. The lists in `ApexWords` are lowercase; compare names with `ignoreCase = true`.
- SOQL and DML words (`order`, `group`, `count`, `insert`) are also ordinary names in Apex. Handle both meanings.
- The SOQL colors were matched to the user's VS Code screenshots: keywords white, fields and `USER_MODE` blue, objects teal, bound variables light blue. Keep them that way.
- Half-typed code must never throw. `testIncompleteCodeDoesNotFail` covers this.
- File lookups skip `.sfdx`, `.sf` and `.history`, which hold copies. The exception is `StandardApexLibrary` in `.sfdx/tools`, used for built-in classes.
- `.soql` files are a dialect of Apex (`SoqlLanguage`), so Apex extensions apply to them too. The whole file is one query (`ApexOutline(isQuery = true)`): ask `inQuery`, not `queryAround`, whether a name is in a query.
- A new color category needs all of: `ApexTokens` or the annotator, `ApexColors`, `ApexSyntaxHighlighter`'s map, a row in `ApexColorSettingsPage`, both files in `resources/colorSchemes`, and the table in SETUP.md.

### How LWC support works

- Only files under a folder named `lwc` count. Tests need paths such as `lwc/myCard/myCard.html`.
- `LwcTemplate`: accepts LWC syntax in HTML. Mistakes such as a misspelled directive must still be reported.
- `LwcResolver`: from a name in a template to the class member. `LwcScript`: reads members, imports and exports from a script. `LwcModules`: finds the file behind an import and follows re-exports.
- `MarkupCompletion` (`MarkupCompletionContributor`, registered for `language="HTML"`): SLDS classes in `class`/`styleClass` and `lightning-*`/`aura:*`/`apex:*`/`c-*`/`c:` tags plus LWC directives. Scoped to `LwcTemplate.contains` or `SalesforceMarkup.fileOf` (both LWC `.html` and Aura/Visualforce extensions); SLDS list lives in `Slds.classes`.

### How Aura, Visualforce and email files work

- They use the IDE's HTML file type; `SalesforceMarkup` only adds colors for `{!expressions}` and hides false warnings. A new extension goes in both `plugin.xml` and `SalesforceMarkup.EXTENSIONS`.
- The IDE does not check tags directly inside an unknown parent such as `<aura:component>`, so tests for mistakes need a `<div>` around them.

### How orgs work

- `ActiveOrg` reads the CLI's own files (`.sf/config.json` in the project, then in the home folder, and `~/.sfdx/alias.json`) because running `sf` takes seconds. The status bar rereads them every 2 seconds, which also catches switches made in a terminal.
- `SfOrgs` keeps only the fields the picker needs. Never store or show access tokens from `sf` output.

### How running a command works

`Sf.run` -> `Sf.start` -> console output plus an `SfNotification`.

- `SfNotification` shows "Running" with Cancel until `finished`, `completed`, `failed` or `cancelled` is called. Every path must call one of them, or the running notification never closes.
- Both notification groups are `STICKY_BALLOON`, because the plugin closes the balloons itself: running ones when the action ends, finished ones after 30 seconds (`closeLater`). They stay in the IDE's Notifications list.
- Cancel only stops the local process. The org may still finish a deploy or delete, and the message must say so.
- `onDone` runs on a background thread, also after a failure. Check that the expected file exists before opening it, and use `invokeLater` for UI.

### SF: New and Execute Anonymous

- A new kind of component is an entry in `NewComponent`, an action class, and a line in `plugin.xml`. The same `SfTools.New` group is used by the right-click menu and the + icon in the status bar.
- SOQL queries and saved scripts are not `NewComponent`s: the CLI has no template for them, so `ScriptFolder` writes them to `scripts/soql` and `scripts/apex`.
- Other new files go to the matching folder nearest to the selection, or else the default package in `sfdx-project.json` (`NewComponent.targetFolder`).
- `TriggerObjectField` opens with common and project objects at once, then adds the org's list when it arrives. Keep it usable while loading and without an org.
- `SfExecute` runs all Apex scripts and queries. The org rejects comments in SOQL and more than one query, so `Soql.withoutComments` and `queryProblem` come first.
- `AnonymousApex` keeps the last code and 50 scripts as plain text. Scripts are saved to `scripts/apex` only when the user checks the box.

## Conventions

- Menu actions extend `SfAction` and are named `SF: ...`. Menu order is checked by `MenuTest`.
- Commands with output the user should see go through `Sf.run`, which shows the output in the Salesforce tool window and the running, completed and failed notifications. Pass a title and what it works on. Commands whose output is parsed use `Sf.commandLine` with `CapturingProcessHandler`, on a background thread; user actions among them show an `SfNotification` themselves, as SF: Diff does.
- An action that needs an org reads `ActiveOrg.read(project)` and opens `OrgPicker` when there is none. Pass `--target-org` when a dialog has named the org.
- Do not add confirmation dialogs for actions; run them directly. Exceptions (UI dialogs, not terminal): SF: Delete; Execute Anonymous “replace existing script?” and “clear history?”. (User preference; may change later.)
- Apex and LWC scripts are read by code patterns (`ApexOutline`, `LwcScript`), not a full parser. The plugin does not depend on the JavaScript plugin's classes.
- For each fix that hides or changes something, also test the case that must stay the same, as in `testMistakesAreStillReported`.
- Icons are 16x16 SVGs in `resources/icons`; a `_dark` copy is used in dark themes.
- What the plugin remembers between restarts goes in the project's workspace file (`AnonymousApex`), never in files that git tracks.
- Slow org data is cached per project in a service (`SfOrgCache`, `TriggerObjects`).

## Gotchas

- The user's IDE is newer than the one tests run on (`build.gradle.kts`) and has Ultimate off, so do not rely on Ultimate features. That is why GitHub workflow highlighting is built here.
- `sf` is `sf.cmd` on Windows and runs through `cmd.exe /c`. Avoid arguments with spaces or quotes: use paths relative to the project, `--file` for queries and Apex code, and the `workDir` parameter of `Sf.run` for a folder outside the project.
- Use `sf template generate ...`; the older `sf apex generate ...` forms are deprecated.
- `sf project retrieve start --output-dir` must be inside the project. SF: Diff therefore retrieves into a temporary project of its own.
- Judge `sf ... --json` by the JSON, not the exit code. A retrieve succeeds even when some components are not in the org.
- `LwcImportGotoDeclarationHandler` has `order="first"`; otherwise the IDE's own handler stops at the import line.
- Status bar widgets need `order="first, after <previous id>"` to stay next to the org name.
- LWC names used only in a template look unused to the IDE. `LwcUnusedMemberSuppressor` handles that.
- HTML completion's default prefix stops at `:` and sometimes `-` (`<aura:i` gives prefix `i`), and in `BasePlatformTestCase` a single matching variant is auto-inserted so `lookupElementStrings` is null and `completeBasic()` returns null/empty. `MarkupCompletionContributor` sets its own `PlainPrefixMatcher` and `InsertHandler` to avoid doubled `lwc:`/`aura:` prefixes; test insertion text, not just `lookupElementStrings`.
- Text injected from YAML must have its indentation removed, or heredocs break.
- Plugin Verifier 1.411 cannot resolve 2026.3's `com.intellij.modules.xml` pluginAlias (the XML classes live in the bundled `com.intellij.xml` plugin); `verifier-ignored-problems.txt` ignores only that cascade of false positives. Signing keys live in `~/.simsforce-signing`, outside the repo.
- Pushing a large pack over HTTPS with git 2.41 fails with `RPC failed; HTTP 400` (chunked request rejected by GitHub-Babel); pass `-c http.postBuffer=524288000` to `git push`.

## Other files

- `LICENSE` stays: the project started from JetBrains' Apache-licensed plugin template, and README.md links to it.
- The file list in SETUP.md is incomplete. The table in README.md is the current one.
- `marketing/screenshots` (1280x800 PNGs) and `marketing/video/simsforce-demo.mp4` are Marketplace assets built from the real color schemes and UI labels, not live IDE captures.
