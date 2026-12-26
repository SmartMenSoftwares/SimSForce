# SimSForce – minimal IntelliJ plugin for Salesforce

- Right-click a file or folder -> **SF: New / SF: Execute / SF: Deploy / SF: Retrieve / SF: Diff / SF: Run Test / SF: Delete**.
- Click the org in the status bar -> search and switch orgs, or add a new one.
- Click the arrow icon next to it -> open the active org in the browser. Click + -> SF: New.
  Output streams to the **Salesforce** tool window at the bottom.
- Apex syntax highlighting for `*.cls`, `*.trigger`, `*.apex` and `*.soql`, with its own color page:
  Settings -> Editor -> Color Scheme -> **Apex**.

- Aura, Visualforce and email template files (`*.cmp`, `*.page`, `*.email` ...) open as HTML.

## Files

```
src/main/kotlin/com/simsforce/sftools/SfTools.kt                  CLI actions + console
src/main/kotlin/com/simsforce/sftools/SwitchOrg.kt                org list + Switch Org picker
src/main/kotlin/com/simsforce/sftools/ActiveOrg.kt                active org lookup + status bar item
src/main/kotlin/com/simsforce/sftools/apex/ApexLanguage.kt        language, file type, word lists, stub parser, commenter
src/main/kotlin/com/simsforce/sftools/apex/ApexHighlighting.kt    lexer, highlighter, method-call annotator, color page
src/main/kotlin/com/simsforce/sftools/apex/ApexOutline.kt         finds the declarations in one file
src/main/kotlin/com/simsforce/sftools/apex/ApexNavigation.kt      Go to Declaration
src/main/resources/META-INF/plugin.xml                           registrations
```

## Setup

1. Create the project from JetBrains' official **IntelliJ Platform Plugin Template** on GitHub
   ("Use this template"). It ships a working Gradle build, so you don't hand-write build config.
2. Open it in IntelliJ IDEA (free tier is fine).
3. Delete the template's sample Kotlin code, and copy in the files above
   (replace the template's `plugin.xml`).
4. Remove any references the template's `gradle.properties` / `build.gradle.kts`
   still has to the deleted sample classes, if the build complains.
5. Run the Gradle task **runIde** -> opens a sandbox IDE with the plugin. Open your
   `sfdc-rr-mp` project there and test.
6. Run **buildPlugin** -> zip in `build/distributions/`.
7. Install in your real IDE: Settings -> Plugins -> gear icon -> **Install Plugin from Disk...**

## Before installing: remove your manual "Apex" file type

If you created a custom file type named **Apex** (Settings -> Editor -> File Types),
delete it. It uses the same name and claims `*.cls` / `*.trigger`, so it would
override the plugin's highlighter.

## Color categories

| Category | Matches |
|---|---|
| Keyword | `public class static void with sharing ...`, and `USER_MODE` in a query |
| Control keyword | `new if else for return try catch ...` |
| Type | `String Boolean Integer Id SObject Exception ...` |
| Collection | `List Set Map` |
| DML | `insert update delete upsert merge undelete` |
| SOQL | `SELECT FROM WHERE AND OR IN LIKE LIMIT ORDER BY ...`, and `WITH` and `FOR UPDATE` in a query |
| Platform class | `System Database Schema Test ApexPages Limits JSON ...` |
| Annotation | `@RemoteAction @AuraEnabled @IsTest ...` |
| Literal | `null true false` |
| Constant | `ALL_CAPS` words |
| Object | custom objects (`__c __mdt __e ...`) and the object after `FROM` |
| Field in code | `record.Status__c`, `record.Name`, `new Account(Name = 'x')` |
| Field in a query | field names inside `[SELECT ...]` |
| Method call | any word followed by `(`, except constructors (`new Foo(`) |
| Class name | other words starting with a capital letter |
| Identifier, String, Number, Comments, Operator | as named |

Matching is case-insensitive. Edit the word lists in `ApexWords` (ApexLanguage.kt).

The default colors follow VS Code's classic dark and light palettes, and live in
`src/main/resources/colorSchemes`. Classes and objects share a color. Annotations and operators
use your theme's colors. Anything you set on the **Apex** color page overrides the defaults.

## Limits

- Pattern-based: no full parser, so no completion or error checking. Go to Declaration covers common code.

## Requirements

- `sf` CLI on PATH (`where sf` must find it). Restart IntelliJ after installing the CLI.

## Notes

- Deploy/Retrieve use paths relative to the project root, so spaces in the
  OneDrive path don't break the command.
- The status bar org list shows your logged-in orgs grouped by type, with a search box that
  matches names and types (`sandbox acme`), and sets the project-local default
  (`sf config set target-org`). The first load can take several seconds; the list is then
  remembered until you pick **Refresh list**, add an org, or reopen the project.
- The status bar shows the active org (`SF: <alias>`); click it to switch. It reads the project's
  `.sf/config.json`, then the global one, and picks up switches made in a terminal within seconds.
- **Add new org**'s sandbox option uses test.salesforce.com; if your sandbox requires
  My Domain login, edit the URL in `addOrg` (SwitchOrg.kt).
- Add shortcuts: Settings -> Keymap -> search "SF:".
