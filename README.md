## Description

The plugin Implements a confluence macro to render remote markdown file from various pre-defined sources (e.g. Git, Subversion, ...) on Confluence Wiki pages. 
Rendering is performed using [flexmark-java](https://github.com/vsch/flexmark-java) library.

> **Note:** Confluence search does not work on such pages as their content is actually not present in Confluence database but rendered in real-time upon page opening.

## Upgrading to version 3.x

Pages that use the macro need no change: the macro keeps its name and parameters, and the configured sources and the "Allow Plain URL" setting are kept.

The plugin key changed over time: the internal 01.xx builds have `MarkdownRendererPlugin`, 2.0.0 has `confluence-markdown-macro`, 2.1.0 and later
`markdown-renderer-plugin`. From 2.1.x, uploading 3.x is an ordinary update. From an older build "Manage apps" sees 3.x as another app that registers the
same macro, so:

1. In "Manage apps" uninstall the old "Markdown Renderer Plugin for Confluence" first, then upload the 3.x jar right away: in between, pages show
   "unknown macro". If 3.x was uploaded first and the old app uninstalled after it, pages show "unknown macro" until 3.x is disabled and enabled again in
   "Manage apps" (or Confluence restarts).
2. Right after the upload, a Confluence Admin ticks "Raw HTML" for the sources whose markdown needs HTML (`<br>`, `<details>`, ...): every source starts
   escaped. HTML on Plain URL pages is always shown as text.
3. Sources configured before stay active. From now on Space Admins only add sources, which wait for approval (see [Source List Configuration](#source-list-configuration)).
4. The Sources screen is at `/plugins/markdown-renderer-plugin/manageSources.action` (Space Tools -> Apps -> Markdown Renderer): bookmarks of the old address stop working.

Going back to an older version makes pending and inactive sources usable again (delete those first), and saving the source list there drops the Raw HTML
and status of every source.

## Administrator Configuration

### Source List Configuration

The list of sources the plugin proposes to the users is kept by two kinds of administrators:

| | Space Admin | Confluence Admin (administrator of the whole Confluence) |
| --- | --- | --- |
| Sees the configured sources and their status | yes | yes |
| Adds a source | yes, but it stays **inactive** until a Confluence Admin approves it | yes, it is active at once |
| Approves a source added by a Space Admin | no | yes |
| Deactivates a source (and activates it again) without deleting it | no | yes |
| Edits or deletes a source | no | yes |
| Sees and changes the "Allow Plain URL" switch | no | yes |

A source has one of three statuses:
- **Active** -> the macro offers it and uses it.
- **Pending approval** -> added by a Space Admin, waits for a Confluence Admin.
- **Inactive** -> switched off by a Confluence Admin: it stays in the list with all its settings and can be activated again, but nobody can use it meanwhile.

A source that is not active is not offered in the macro, and a macro that names it shows the "no longer available" message (see below) until the source is active again.
These rules are checked by the server, not only by hiding buttons.

> **Who is a Space Admin:** Confluence makes the owner of a personal space its administrator, so in practice almost every user who may create a personal space
> can open this screen from it (Space Tools -> Apps). They see the URL, the user and the status of every source (never a password) and can submit new sources,
> which do nothing until a Confluence Admin approves them. Keep that in mind when naming sources and technical users.

The screen is reached through the following steps:

1. Go to "Space Tools" --&gt; "Apps" (a Confluence Admin can use any space, also one they do not administer)
2. In the screen select "Markdown Renderer" tab
3. A Confluence Admin sees the full screen (nothing is configured yet):

   ![initialAdminScreen](src/main/resources/images/initialAdminScreen.png)

   The "Sources" card lists the sources the plugin proposes to users. "+ Add source" opens the "Add a source" form:

   ![addSourceScreen](src/main/resources/images/addSourceScreen.png)

   A Space Admin sees the same list, but only the shortened screen: no "Approve", "Deactivate", pencil and trash can, and no "Allow Plain URL" switch.
   The "Add a source" form is the same and its button reads "Submit for approval":

   ![spaceAdminScreen](src/main/resources/images/spaceAdminScreen.png)

   Each source has the following parameters:
   - Name -&gt; name of the source, must be unique.
   - Type -&gt; source type either Git or SVN (a Plain URL source is technical and cannot be added here, see "Allow Plain URL" below).
   - URL -&gt; base address of the files repository (e.g. [https://github.com](https://github.com)).
   - User -&gt; username of the user used to connect to files repository. It is advised to use a pre-defined technical user and not a personal one.
   - Password -&gt; password of the user used to connect to files repository. It is never shown again: when editing a source, leave the field empty to keep the saved password. Changing the URL requires entering the password again.
   - Raw HTML -&gt; whether HTML written in the markdown of this source is shown as text (**escaped**, the default) or rendered (**allowed**). See the note below.

   For a Confluence Admin, "Approve" in the row of a pending source makes it active (a notice above the list tells how many wait; check the URL, the user and Raw HTML first).
   The pencil replaces the source's row with the same form filled with its data ("Save changes" or "Cancel"; if a save is refused, the form stays open with what you typed;
   editing a pending or inactive source does not change its status; if someone else deleted the source while the form was open, saving adds it again as a new active source, which needs the password), and the trash can deletes the source after a confirmation.
   "Deactivate" switches an active source off (the row turns grey and the button becomes "Activate"); a pending source is approved, not activated.
   "Approve" works only if the source is still what the page showed: if it was deleted and added again meanwhile with another type, URL, user or Raw HTML,
   the page asks to check it and approve again (the password is not compared: it is never shown).
   The "Allow Plain URL" switch at the bottom (Confluence Admin only) enables the Plain URL source for users, refer to section [Plain URL Parameters](#1) for more information.

> **Note:** the list of sources is shared by the whole Confluence instance, not kept per space: every Space Admin sees the same sources, and every macro on every page uses the active ones.
> Passwords are never shown on the screen, but anyone who can change a source can point it to another server (this needs the password to be entered again), which is why only a Confluence Admin can.
> Sources saved before the approval existed stay active.
> Going back to a plugin version without approval makes every pending and inactive source usable again: delete the ones that must not be used first.
> Every change on the screen is protected by a security token (XSRF), so a form on another site cannot change sources on behalf of a logged-in admin.
> Changes are made one at a time across the cluster; if another one holds the list for more than 10 seconds, the screen says so and changes nothing.
>
> **Raw HTML** is decided per source, by the administrator (a Space Admin asks for it in the form, a Confluence Admin sees it as "Allowed" in the list before approving), never in the macro on a page. A source is not one repository: the page editor picks the project, repository, branch and path
> in the macro (for Subversion the client, branch path and path), so "the markdown of this source" is everything the source's technical user can read. Allowed HTML runs as script
> in the session of everyone who opens the page, so tick it only if you fully trust everyone who can change anything in that reach, and every page editor, who can point a macro at it.
> For a Git source with the ref switcher that also means everyone who can push a branch matching Ref Filter.
> Sources saved before the setting existed are escaped, so tags such as `<br>` or `<details>` in their markdown are shown as text until the setting is ticked.
> Whichever way it is set, a link or image written in markdown whose target starts with `javascript:`, `vbscript:` or `data:` (except `data:image/...` images, which the plugin inlines itself)
> is neutralised: the link goes to `#`, the image is left out. HTML written by hand in the markdown is not checked: with raw HTML allowed it is rendered as is, `<a href="javascript:...">` included.

Here is an example of a configured Sources List:

![filledAdminScreen](src/main/resources/images/filledAdminScreen.png)


> **Note:** when used within a page, plugin works by referencing the selected source based on its name. In case this source is renamed and/or removed, plugin will then display the following message instead:
>
> ```
> Source with name[<NAME_OF_SOURCE>] no longer available. Contact a Confluence administrator and/or pick another available source.
> ```
>
> Therefore if any source starts using this name again, plugin will automatically refer to this source.

### Load limits

A page with a directory of markdown files downloads every file (and its images) from the git server on each view. To keep that bounded:

| JVM option                          | Default | Meaning                                                                                      |
| ----------------------------------- | ------- | -------------------------------------------------------------------------------------------- |
| `-Dmdrenderer.fetchThreads=<n>`     | 16      | Threads that download files for all directory views together (one pool for the whole instance) |
| `-Dmdrenderer.directoryTimeoutMs=<ms>` | 30000 | Total time of one directory view (checking the path, listing the directory, waiting for files and rendering them). When it passes, no more files are requested; the files already downloaded when their turn comes are shown, up to the first one still missing. It also caps the directory check every Git view makes, single files included: when the check alone runs out of it, the file is not requested either and only the warning is shown, so keep the limit well above the answer time of the git server. Not counted: looking up the git server's name (DNS); the OS resolver's timeout bounds it, and Java caches the answer for 30 s |
| `-Dmdrenderer.refsCacheMs=<ms>`     | 60000   | How long the branch / tag list of a repository and filter is kept                            |
| `-Dmdrenderer.refFilterTimeoutMs=<ms>` | 5000 | Time limit for the Ref Filter, see [Ref switcher](#ref-switcher)                             |

None of these is configurable in the Confluence UI: they are instance-wide.

**Why 16 threads.** The number is an estimate, not a measurement. Busy threads = directory views per second x files per view x seconds per file.
For about 500 users and about 100 directory pages out of 1000, assuming 10 pages viewed per user per hour (about 1.4 views per second, 10% of them directories),
a peak 5 times the average, 10 files per directory and 0.3 s per file (with its images):

- steady state: about 0.4 busy threads, peak: about 2;
- worst burst (100 people open the same directory page within 30 s): about 10 threads.

One view downloads up to 4 files at a time, so 8 threads serve only two views at full speed; 16 covers the burst above with headroom.
More threads do not help much: every thread is one more parallel request to the git server, and the pool is also what protects it from a flood of page views.
When all threads are busy the fetches wait in a queue, and a view that does not get its files within the time limit shows the ones it has with a "Time limit reached" warning.
Raise the value if that warning shows up on your instance, after checking how loaded the git server is. Measure first: the 0.3 s per file above is an assumption.

## User Configuration

When using the plugin, depending on the underlying source type of the source selected by the user in the "Edit ´Markdown Renderer Plugin Macro´ Macro screen", various parameters should be filled.

In the page editor the macro is shown as a card with the configured source: its type and name, server, repository / client, file, branch, state of the branch / tag switcher and Ref Filter,
so there is no need to open the macro settings to see where the markdown is taken from. For Plain URL only the address without credentials is shown.

The "Edit ´Markdown Renderer Plugin Macro´ Macro" screen is larger than the standard Confluence macro dialog: up to 1100 px wide and 900 px high (at most 92% of the window width and 88% of its height).
The parameters take 35% of the width and the preview the other 65%, and the input fields fill their column, so there is no horizontal scrolling. Other macros' dialogs are not affected.

### Git Parameters


| Name                  | Required | Default Value | Description                                                                                                                        |
| --------------------- | -------- | ------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| Project Key           | Y        | N/A           | Key of the project (e.g. CDT-PRODUCTS-COMMONINTERFACES, CDT-CLIENTS-OWI\_AUTRFBNK)                                                 |
| Main Repository       | Y        | N/A           | Repository within project/client folder where markdown file is located (e.g. dialects)                                             |
| Path to Markdown File or Directory | Y | N/A | Path from Main Repository to markdown file (e.g. boricah2h/README.md) or to a directory, see [below](#directory-of-markdown-files) |
| Branch                | N        | master        | Branch name or other reference (commit hash, tag)                                                                                  |


#### Directory of markdown files

If "Path to Markdown File or Directory" points to a directory, every markdown file (`.md`, `.markdown`) directly in it is rendered one after another,
as if each had its own macro, each under a header with its path. `README` comes first, the rest by name. Use `/` for the repository root.
The ref switcher and Branch work as for a single file: the files are listed on the selected ref.

- "Hide file names when path is a directory" (off by default): by default each file is shown under a header with its path and a line below it. On: the files follow each other with a gap and no headers. The checkbox is disabled while the path looks like a markdown file (`.md`, `.markdown`) and has no effect for a single file.
- Subdirectories are not searched.
- If the type of the path cannot be checked (e.g. no access), a warning with the reason is shown above the result and the path is rendered as a single file.
  If the check runs out of the time limit, only the warning is shown: a server that slow would keep the page waiting a second time for the file.
- At most 50 files are shown (a warning tells how many were skipped), and rendering stops once the fetched markdown exceeds about 3 MB or the time limit passes, see [Load limits](#load-limits).
- Every page view asks the git server whether the path is a directory (1 request), lists it (1 request per 1000 entries), and downloads each file (1 request) and each image in it (1 request), so prefer small directories.
- Headings keep their own ids, so files with the same heading text produce duplicate anchors on the page.

#### Ref switcher

The "Branch / tag switcher" section of the macro screen holds these parameters:


| Name                               | Required | Default Value          | Description                                                                                                                                                                                          |
| ---------------------------------- | -------- | ---------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Show branch / tag switcher on page | N        | false                  | Turns the drop-down on/off. Off keeps Ref Filter, so turning it back on restores it                                                                                                                  |
| Ref Filter                         | N        | `refs/(heads|tags)/.*` | Regex matched against the full ref id: `refs/heads/.*` only branches, `refs/tags/.*` only tags, several patterns joined by `|` (e.g. `refs/heads/release/.*|refs/tags/v.*`). Empty means the default |


When the switcher is on, a "Branch / tag" drop-down is shown above the rendered markdown. It lists the branches and then the tags
of the repository whose full id (`refs/heads/...`, `refs/tags/...`) matches the filter, 100 most recently modified of each kind.
Picking a ref reloads the page with `?mdref=<ref id>` in the URL, so the link can be shared. Without `mdref` the Branch parameter is rendered.

- Only refs listed in the drop-down can be opened: any other `mdref` value shows a warning and falls back to Branch.
- `mdref` applies to every macro with a ref switcher on the page.
- The list of refs is kept for 60 seconds per repository and filter (see [Load limits](#load-limits)): a branch or tag pushed in the last minute may be missing from the drop-down, and its `mdref` link shows "Ref [...] is not available" until the list is refreshed. A Ref Filter time-out message is kept for the same time.
- The drop-down is shown on page view and macro preview only, exports (PDF, Word, ...) render Branch.

Ref Filter is a regular expression, matched against the refs with a time limit of 5 seconds in total (the drop-down then shows "Could not load branches and tags" and `mdref` is ignored).
Administrators can change the limit with the JVM option `-Dmdrenderer.refFilterTimeoutMs=<milliseconds>`.
A ref whose name is so long that the pattern overflows the stack on it is left out of the list (a warning goes to the Confluence log), the other refs are listed as usual.

> **Note:** anyone who can push to a ref matching the filter can make a page show their content through a `mdref` link, so keep the filter to refs you trust (e.g. release branches and tags).
> If raw HTML is allowed for the source (see [Source List Configuration](#source-list-configuration)) this also lets them run script in the viewer's session.

### Subversion Parameters


| Name                  | Required | Default Value | Description                                   |
| --------------------- | -------- | ------------- | --------------------------------------------- |
| Client Country        | Y        | N/A           | Client country name                           |
| Client Code           | Y        | N/A           | Customer code                                 |
| Branch Path           | N        | branches/int  | Path from Client Code folder to Branch folder |
| Path to Markdown File | Y        | N/A           | Path from Branch folder to markdown file      |


### <span id="1"> Plain URL Parameters


| Name      | Required | Default Value | Description                                              |
| --------- | -------- | ------------- | -------------------------------------------------------- |
| Plain URL | Y        | N/A           | Complete URL, with clear username and password within it |


> **Note:** This approach is mainly kept for legacy reasons but using it is unadvised as it uses clear credentials, which might pose a security risk.
> HTML in the markdown of a Plain URL page is always shown as text: "Raw HTML" is a setting of the sources in the list, and Plain URL has none.
> A legacy page that relied on HTML coming through a Plain URL now shows the tags as text.

## Features

Only HTTPS protocol is supported for Git. For Subversion and Plain URL, both HTTP and HTTPS are supported.

Images can be embedded in two ways:

- Through their direct base64 string representation.
- Through their relative path to the markdown file being rendered (Git only; `png`, `jpg`, `jpeg`, `gif`, `svg` and `webp`). Absolute addresses are left as they are.
  Inline images (`![alt](pics/a.png)`) and reference images (`![alt][logo]` with `[logo]: pics/a.png`) both work, except a reference that a link uses too.
  The path is read as markdown reads it: `%XX` (UTF-8) and backslash escapes are decoded, a `?query` is dropped, a `#fragment` is kept (it can pick an SVG view).

A markdown file larger than 10 MB is not loaded, whatever the source (for Git this also applies to an image).
Images of one markdown file are embedded up to 10 MB in total, counting an image as often as it is shown (it is loaded once); the images over that limit keep their path.

Supported Confluence extensions:

- Tables
- Table of Contents
- Code block



#### Example of rendering images through base64 code

> README.md:
>
> ```
> ![base64Image](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAABK0AAAS7C....)
> ```

#### Example of rendering images by relative path

> File structure:
>
> ```
> root folder
> ├── README.md
> └── pictures
>     └── image.png
> ```
>
> README.md:
>
> ```
> ![relativePathImage](pictures/image.png)
> ```

## Local testing

```bash
docker compose up -d          # Confluence 8.5.4 + Postgres, http://localhost:8090 (first start takes a few minutes)
scripts/confluence-timebomb-license.sh --print-key   # paste into the setup wizard's license step
```

After the wizard, create `confluence-test.env` (git-ignored) with `CONFLUENCE_ADMIN_USER=` and `CONFLUENCE_ADMIN_PASSWORD=` (the admin of the wizard),
and `E2E_SPACE_ADMIN_PASSWORD=`, `E2E_USER_PASSWORD=`, `E2E_CONFLUENCE_ADMIN_PASSWORD=` (any values: the passwords the e2e script below gives the users it creates), then run `scripts/confluence-timebomb-license.sh` every time the 3-hour Atlassian timebomb license expires (the site turns read-only).

Install the plugin with `mvn package` and "Manage apps" --&gt; "Upload app" (`target/markdown-renderer-plugin-1.0-SNAPSHOT.jar`). Then
`scripts/confluence-test-sources-approval.sh` checks the roles of the Sources screen on that instance with real requests: it creates the users `e2e-spaceadmin`, `e2e-user` and `e2e-confadmin`
(a Confluence Admin through the group `e2e-admins`, with no right in the space, who must still reach the screen; taken out of the group at the end), adds a source as the Space Admin, tries the forbidden actions, approves it, deactivates and activates it as the Confluence Admin and removes it (the space is `MDR`, or set `SPACE_KEY`).
The addresses and names it uses are at the top of the script.

The pictures of the Sources screen in this README are made by `scripts/take-screenshots.sh` (node and Chrome are needed, run the script above once first so that its users exist):
it fills the instance with the abstract sample data defined in `scripts/screenshots/take-screenshots.js`, shoots the screen as each role sees it and removes the sample data again.
Look at every picture afterwards: nothing real (customer codes, real hosts, personal names) may be on it.
