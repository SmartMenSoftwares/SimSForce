# SimSForce

An IntelliJ IDEA plugin for Salesforce development. It adds right-click Salesforce CLI actions, shows the active org in the status bar, and adds highlighting and Go to Declaration for Apex code.

## Features

### Right-click menu

Right-click in the project tree or the editor. Command output appears in the **Salesforce** tool window at the bottom of the IDE. A notification shows when an action is running, with a **Cancel** link, and another when it has completed or failed, which closes after 30 seconds.

| Action | What it does |
|---|---|
| SF: New | Creates an Apex class, test class, trigger, Lightning web component, Aura component, Visualforce page or Visualforce component, and opens it. For a trigger, choose the object from a searchable list of the active org's objects. **SOQL Query** creates a `.soql` file in `scripts/soql`. **Execute Anonymous** runs Apex code in the active org, starting with the code you selected, or else the code from last time. **History** lists the last 50 scripts you ran in this project. Check **Save to file** to keep a script in `scripts/apex`. **Salesforce Project** creates a new project in a folder you choose, and opens it |
| SF: Execute | Runs an `.apex` script or a `.soql` query in the active org. Runs the selected text, or the whole file when nothing is selected, including unsaved changes. Comments in a query are left out, because Salesforce rejects them. Scripts also appear in the Execute Anonymous history. Only shown for these files |
| SF: Deploy | Deploys the selected files or folders |
| SF: Retrieve | Retrieves the selected files or folders and reloads them in the IDE |
| SF: Diff | Compares the selected files or folders with the active org. The org's version is on the left. Nothing in the project changes unless you edit the right side |
| SF: Run Test | Runs the selected test classes. Only shown for Apex classes with `@isTest` |
| SF: Delete | Deletes the selected files or folders from the active org **and** the project, after you confirm |

To add a keyboard shortcut, go to **Settings > Keymap** and search for the action name. **SF: Open** and **SF: Switch Org** are not in the menu but can have shortcuts too. With a Visualforce page, Lightning page, flow or agent selected, the **SF: Open** shortcut opens it in its builder.

### Active org in the status bar

The status bar shows the org your commands will use, for example `SF: my-sandbox`.

- Hover to see the username, and whether the org is set for this project or is your global default.
- Click to open your org list, grouped into Production, Sandbox, Scratch, Developer and Trial. Pick an org to make it this project's default.
- Search by name or type: `sandbox` shows all sandboxes, `sandbox acme` narrows them down.
- Choose **+ Add new org...** in the list to log in to another org in your browser. It becomes the active org.
- Click the arrow icon next to the org name to open that org in your browser.
- Click the **+** icon to open the **SF: New** menu.
- Switches made in a terminal show up within a few seconds.

### Apex highlighting

`.cls`, `.trigger` and `.apex` files get separate colors for keywords, types, DML, SOQL, platform classes, annotations, collections, objects, method calls and more. Fields have one color in queries and another in code. The default colors follow VS Code's classic dark and light palettes. Change them in **Settings > Editor > Color Scheme > Apex**. [SETUP.md](SETUP.md#color-categories) lists every category.

`.soql` files use the same colors, and Ctrl+Click works on their custom objects and fields.

### Go to Declaration

**Ctrl+Click** a name, or press **Ctrl+B**, to open where it is declared:

- Apex classes, inner classes, constructors, methods, fields, variables and constants, including inherited members
- Custom objects and fields, if their metadata is in the project
- Built-in Salesforce classes such as `Database` and `ApexPages`, if the project has the `.sfdx/tools` folder that the Salesforce extensions for VS Code generate

When there are several matches, such as overloaded methods, the IDE shows a list to choose from.

### Metadata XML

The Salesforce metadata namespace in `-meta.xml` and `package.xml` files is accepted, so it no longer shows as "URI is not registered".

### Lightning Web Component templates

HTML files under `lwc/` are no longer flagged for valid LWC syntax: directives such as `lwc:if`, `if:true` and `for:each`, `{expressions}`, and component tags such as `lightning-button` and `c-my-component`. Misspelled directives and other HTML mistakes are still reported.

**Ctrl+Click** a name in an `{expression}`, or press **Ctrl+B**, to open the field, getter or method in the component's `.js` or `.ts` file. Loop variables, such as `row` in `{row.name}`, open the `for:item`, `for:index` or `iterator:` that declares them.

In a component's `.js` or `.ts` file, do the same on the path of an import:

- `"c/revenueUtility"` opens that component's script.
- `"@salesforce/apex/Utility.searchRecords"` opens the Apex method. `@salesforce/apexContinuation/` works the same way.
- `"@salesforce/schema/Object__c.Field__c"` opens the field's metadata file, if it is in the project. Without one, it opens the object's.

A name imported from another component, such as `showToast` above, opens where that component defines it. This works in the import and wherever the name is used.

In the component's `.js` or `.ts` file, methods, getters and fields that a template uses, such as `handleSort` in `onsort={handleSort}`, are no longer grayed out as unused. Members that neither the code nor a template uses still are.

### Aura, Visualforce and email templates

`.cmp`, `.app`, `.evt`, `.intf`, `.design`, `.auradoc`, `.tokens`, `.page`, `.component` and `.email` files open as HTML, with CSS and JavaScript inside them highlighted too. `{!expressions}` have their own colors. Salesforce tags such as `<aura:if>` and `<apex:page>` are not flagged as unknown.

### GitHub workflows

In `.yml` files under `.github/`, scripts in `run:` are highlighted as shell, and `${{ }}` expressions have their own color. Steps that use another shell, such as `shell: pwsh`, and jobs on Windows runners are left as plain text. This needs the YAML and Shell Script plugins, which come with IntelliJ IDEA.

## Requirements

- IntelliJ IDEA 2026.2 or later
- [Salesforce CLI](https://developer.salesforce.com/tools/salesforcecli) (`sf`) on your `PATH`, in a version that has `sf template generate` (run `sf update` if **SF: New** reports an unknown command). Restart the IDE after installing it.

## Install

1. Build the plugin (see [Development](#development)) or get the `SimSForce-<version>.zip` file from a teammate.
2. In IntelliJ IDEA, go to **Settings > Plugins**, click the gear icon, and choose **Install Plugin from Disk...**
3. Select the zip file and restart the IDE if asked.

If you previously created your own **Apex** file type in **Settings > Editor > File Types**, delete it first. It would override the plugin's highlighting.

## Development

Run these from the project root. On Windows, use `.\gradlew.bat` instead of `./gradlew`.

| Command | Result |
|---|---|
| `./gradlew runIde` | Opens a separate test IDE with the plugin installed |
| `./gradlew test` | Runs the tests |
| `./gradlew buildPlugin` | Creates the installable zip in `build/distributions/` |
| `./gradlew verifyPlugin` | Checks compatibility with supported IDE versions |

The code is in `src/main/kotlin/com/simsforce/sftools`:

| File | Contents |
|---|---|
| [SfTools.kt](src/main/kotlin/com/simsforce/sftools/SfTools.kt) | Menu actions, CLI runner and tool window |
| [SfNew.kt](src/main/kotlin/com/simsforce/sftools/SfNew.kt) | SF: New |
| [ExecuteAnonymous.kt](src/main/kotlin/com/simsforce/sftools/ExecuteAnonymous.kt) | Execute Anonymous, its history and saved scripts |
| [SfExecute.kt](src/main/kotlin/com/simsforce/sftools/SfExecute.kt) | SF: Execute |
| [SfNewQuery.kt](src/main/kotlin/com/simsforce/sftools/SfNewQuery.kt) | SF: New > SOQL Query |
| [SfNewProject.kt](src/main/kotlin/com/simsforce/sftools/SfNewProject.kt) | SF: New > Salesforce Project |
| [TriggerObjects.kt](src/main/kotlin/com/simsforce/sftools/TriggerObjects.kt) | Object list for new triggers |
| [SfCompare.kt](src/main/kotlin/com/simsforce/sftools/SfCompare.kt) | SF: Diff and SF: Delete |
| [SfNotifications.kt](src/main/kotlin/com/simsforce/sftools/SfNotifications.kt) | Running, completed and failed notifications |
| [SwitchOrg.kt](src/main/kotlin/com/simsforce/sftools/SwitchOrg.kt) | Org list and picker |
| [ActiveOrg.kt](src/main/kotlin/com/simsforce/sftools/ActiveOrg.kt) | Active org lookup and status bar item |
| [MetadataXml.kt](src/main/kotlin/com/simsforce/sftools/MetadataXml.kt) | Registers the Salesforce XML namespace |
| [LwcTemplate.kt](src/main/kotlin/com/simsforce/sftools/LwcTemplate.kt) | Accepts LWC syntax in HTML templates, and hides "unused" warnings on members they use |
| [LwcNavigation.kt](src/main/kotlin/com/simsforce/sftools/LwcNavigation.kt) | Go to Declaration from LWC templates |
| [SalesforceMarkup.kt](src/main/kotlin/com/simsforce/sftools/SalesforceMarkup.kt) | Aura, Visualforce and email template files |
| [GithubWorkflow.kt](src/main/kotlin/com/simsforce/sftools/GithubWorkflow.kt) | Highlighting for GitHub workflows |
| [ApexLanguage.kt](src/main/kotlin/com/simsforce/sftools/apex/ApexLanguage.kt) | Apex file type and word lists |
| [Soql.kt](src/main/kotlin/com/simsforce/sftools/apex/Soql.kt) | `.soql` files |
| [ApexHighlighting.kt](src/main/kotlin/com/simsforce/sftools/apex/ApexHighlighting.kt) | Lexer, colors and color settings page |
| [ApexOutline.kt](src/main/kotlin/com/simsforce/sftools/apex/ApexOutline.kt) | Finds the declarations in one Apex file |
| [ApexNavigation.kt](src/main/kotlin/com/simsforce/sftools/apex/ApexNavigation.kt) | Go to Declaration across the project |

Actions and extensions are registered in [plugin.xml](src/main/resources/META-INF/plugin.xml). To highlight more words, edit `ApexWords` in `ApexLanguage.kt`.

## Limitations

- There is no code completion, Find Usages, rename or error checking.
- Go to Declaration reads code patterns rather than compiling it, so some complex expressions have no target. `String`, `List`, `Map`, standard fields and managed package code have no source to open.
- In LWC templates, members inherited from another component or a mixin, and properties of data such as `name` in `{row.name}`, have no target.
- The first time you open the org list in a project, it can take 15 seconds or more to load. After that it is remembered until you choose **Refresh list**, add an org, or reopen the project.
- Sandbox login uses `test.salesforce.com`. If your sandbox requires a My Domain login, change the URL in `addOrg` in `SwitchOrg.kt`.

## License

[Apache License 2.0](LICENSE). Based on the [IntelliJ Platform Plugin Template](https://github.com/JetBrains/intellij-platform-plugin-template) by JetBrains.
