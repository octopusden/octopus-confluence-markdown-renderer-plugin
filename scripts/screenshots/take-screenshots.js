// Retakes the README screenshots of the Sources screen (src/main/resources/images/*Screen.png) on the local test Confluence.
// Run through scripts/take-screenshots.sh. The sample data below is the ONLY data that may appear on a screenshot: keep it abstract
// (example.com addresses, generic names and users, no customer codes, no real hosts), and add to it here, not in the instance.
const puppeteer = require('puppeteer-core');

const OUT = process.argv[2];
const BASE = process.env.CONFLUENCE_URL || 'http://localhost:8090';
const SCREEN = BASE + '/plugins/markdown-renderer-plugin/manageSources.action?key=' + (process.env.SPACE_KEY || 'MDR');
const CHROME = process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
const ADMIN = [process.env.CONFLUENCE_ADMIN_USER, process.env.CONFLUENCE_ADMIN_PASSWORD];
const SPACE_ADMIN = ['e2e-spaceadmin', process.env.E2E_SPACE_ADMIN_PASSWORD]; // created by scripts/confluence-test-sources-approval.sh

const SAMPLE = {
  byConfluenceAdmin: [
    {name: 'docs-git', type: 'Git', url: 'https://git.example.com', user: 'svc-docs'},
    {name: 'docs-svn', type: 'SVN', url: 'https://svn.example.com/repos/', user: 'svc-docs-svn'},
    {name: 'wiki-git', type: 'Git', url: 'https://git.example.com', user: 'svc-wiki', rawHtml: true},
    {name: 'archive-svn', type: 'SVN', url: 'https://svn.example.com/archive/', user: 'svc-archive', deactivate: true},
  ],
  bySpaceAdmin: [{name: 'team-docs', type: 'Git', url: 'https://git.example.com', user: 'svc-team'}],
  form: {name: 'new-docs', url: 'https://git.example.com', user: 'svc-docs', password: 'not-a-real-password'},
};
const SAMPLE_NAMES = [...SAMPLE.byConfluenceAdmin, ...SAMPLE.bySpaceAdmin].map(s => s.name);

(async () => {
  if (!OUT || !ADMIN[0] || !ADMIN[1] || !SPACE_ADMIN[1]) throw new Error('usage: CONFLUENCE_ADMIN_USER=.. CONFLUENCE_ADMIN_PASSWORD=.. E2E_SPACE_ADMIN_PASSWORD=.. node take-screenshots.js <output dir>');
  const browser = await puppeteer.launch({executablePath: CHROME, headless: 'new'});
  try {
    async function session(cred) {
      const page = await (await browser.createBrowserContext()).newPage();
      await page.setViewport({width: 1500, height: 1300});
      await page.goto(BASE + '/login.action');
      await page.type('#os_username', cred[0]);
      await page.type('#os_password', cred[1]);
      await Promise.all([page.waitForNavigation(), page.click('#loginButton')]);
      await page.goto(SCREEN);
      return page;
    }
    // a refused change (an expired token, a taken name) would only show as a wrong picture: it stops the run instead
    async function post(page, fields) {
      await page.goto(SCREEN);
      const refused = await page.evaluate(async (url, fields) => {
        const body = new URLSearchParams(fields);
        body.set('atl_token', document.querySelector('input[name=atl_token]').value);
        const answer = await fetch(url, {method: 'POST', body});
        const error = new DOMParser().parseFromString(await answer.text(), 'text/html').getElementById('errMsg');
        return answer.ok ? (error ? error.textContent.trim() : '') : 'HTTP ' + answer.status;
      }, SCREEN, fields);
      if (refused) throw new Error(fields.rqAction + ' ' + (fields.newSourceName || fields.pickedKey) + ' refused: ' + refused);
    }
    const add = s => ({rqAction: 'add', newSourceName: s.name, newSourceType: s.type, newSourceUrl: s.url, newSourceUser: s.user,
      newSourcePwd: 'not-a-real-password', ...(s.rawHtml ? {newSourceAllowRawHtml: 'on'} : {})});

    // the rows of the sample data stay, every other row of the instance goes: by the exact name ("docs-git-old" is not "docs-git").
    // The notice counts the pending sources of the whole instance: it is made to count the sample's only.
    // Confluence's own flags (health checks) slide in a while after the page loaded: hidden by style, not removed once.
    const keepSampleRows = async page => {
      await page.addStyleTag({content: '#aui-flag-container, .aui-flag { display: none !important; }'});
      await page.evaluate(names => {
        document.querySelectorAll('tbody tr').forEach(r => {
          const name = r.querySelector('.mdr-name');
          if (!name || !names.includes(name.textContent.trim())) r.remove();
        });
        const pending = [...document.querySelectorAll('tbody tr')].filter(r => r.textContent.includes('Pending approval')).length;
        const notice = document.getElementById('pendingMsg');
        if (notice) notice.textContent = pending + ' source(s) waiting for your approval.';
      }, SAMPLE_NAMES);
    };

    // only the sample data and the screen itself may be on a picture: other rows of the instance, and Confluence's own flags, are taken out
    async function shot(page, name, {empty = false} = {}) {
      await page.goto(SCREEN);
      await keepSampleRows(page);
      await page.evaluate(empty => {
        if (empty) { // the template's own empty row, for the picture of a fresh installation
          document.querySelector('tbody').innerHTML = '<tr><td colspan="7" class="mdr-empty">No sources yet. Use "Add source" to create the first one.</td></tr>';
          document.getElementById('pendingMsg')?.remove();
        }
      }, empty);
      await (await page.$('.mdr')).screenshot({path: OUT + '/' + name});
    }

    const admin = await session(ADMIN), spaceAdmin = await session(SPACE_ADMIN);
    // the sample data is removed at the end: a source of the instance with one of its names would be removed with it
    const taken = await admin.evaluate(names => [...document.querySelectorAll('.existingName')].map(e => e.textContent.trim())
      .filter(n => names.includes(n)), SAMPLE_NAMES);
    if (taken.length) throw new Error('the instance already has sources named ' + taken.join(', ') + ': rename them, or the sample data in this script');
    try { // a failure while adding still removes what was added: the next run would refuse to start
      for (const s of SAMPLE.byConfluenceAdmin) await post(admin, add(s));
      for (const s of SAMPLE.bySpaceAdmin) await post(spaceAdmin, add(s));
      for (const s of SAMPLE.byConfluenceAdmin.filter(s => s.deactivate)) await post(admin, {rqAction: 'deactivate', pickedKey: s.name});

      await shot(admin, 'initialAdminScreen.png', {empty: true});
      await shot(admin, 'filledAdminScreen.png');

      await admin.goto(SCREEN);
      await admin.evaluate(() => document.getElementById('mdr-add-toggle').click());
      await admin.evaluate(() => document.getElementById('newSourceName').focus());
      await admin.type('#newSourceName', SAMPLE.form.name);
      await admin.type('#newSourceUrl', SAMPLE.form.url);
      await admin.type('#newSourceUser', SAMPLE.form.user);
      await admin.type('#newSourcePwd', SAMPLE.form.password);
      // a screenshot is taken of the page as it is: the form is open, so shoot without reloading
      await keepSampleRows(admin);
      await (await admin.$('.mdr')).screenshot({path: OUT + '/addSourceScreen.png'});

      await shot(spaceAdmin, 'spaceAdminScreen.png');
    } finally {
      // every sample is deleted, also after one delete failed: what stays makes the next run refuse to start
      const failed = [];
      for (const s of [...SAMPLE.byConfluenceAdmin, ...SAMPLE.bySpaceAdmin]) {
        await post(admin, {rqAction: 'delete', pickedKey: s.name}).catch(e => failed.push(e.message));
      }
      if (failed.length) console.error('sample sources left on the instance, delete them by hand:\n' + failed.join('\n'));
    }
  } finally {
    await browser.close();
  }
})().catch(e => { console.error(e); process.exit(1); });
