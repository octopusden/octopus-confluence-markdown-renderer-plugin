# Project instructions

Confluence 8.5.4 (Data Center) plugin that renders markdown from Git / Subversion sources. Java 17, Maven (`mvn -o test`).

## Documentation and screenshots follow the code

- Any change of behaviour the user can see (macro parameters, the Sources screen, roles and rights, JVM options, limits) updates `README.md` in the same change.
  Check the whole README for statements the change makes untrue, not only the section you were working in.
- Any change of the Sources screen (`src/main/resources/adminscreen/sources-definition-screen.vm`) retakes the screenshots with `scripts/take-screenshots.sh`
  (writes `src/main/resources/images/*Screen.png`) and the README shows the new ones. Add a screenshot when a new view appears (a new role, a new form).
- Look at every screenshot after taking it. Nothing real may be on one: no customer codes or names, no real hosts or URLs of any company, no personal user names, no
  passwords. Use only the abstract sample data defined in `scripts/screenshots/take-screenshots.js` (`example.com` addresses, generic names such as `docs-git`).
  If a picture needs more data, add it to that script, never to the instance by hand.

## Tests

- Unit tests: `mvn -o test`. Test URLs are abstract (`https://git.example.com`, `https://svn.example.com/...`), never real addresses.
- The Sources screen and its roles are checked on a real Confluence: `docker compose up -d`, `scripts/confluence-timebomb-license.sh`, install the plugin
  (`mvn package`, then "Manage apps" -> "Upload app"), then `scripts/confluence-test-sources-approval.sh`. The URLs and names the e2e script uses are defined at its top.
  A change of the screen or of who may do what extends that script as well as the unit tests.
- Test credentials live in the git-ignored `confluence-test.env`: the admin's and the passwords of the users the e2e script creates. Never commit them
  or write them into files that are committed; scripts read them from there.

## Sources screen rules (keep them true)

- A space admin only sees sources and adds new ones, which stay unusable until a Confluence administrator approves them. Only a Confluence administrator edits, deletes,
  approves, deactivates / activates sources and changes the Plain URL setting. The server checks this in `AdminSpaceActions`; hiding buttons is not enough.
- Macros and the REST resource read sources through `MarkdownRendererSettings.getDeserializedSourcesMap()` (usable ones only); `getAllSourcesMap()` is for the screen alone.
- `AdminSpaceActions` has getters only: a setter would let a request parameter overwrite a field.
- In the Velocity template flags are compared as text (`"$x" == "true"`): Confluence boxes what a method returns.
