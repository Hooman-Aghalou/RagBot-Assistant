const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const {chromium, request} = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');

async function run() {
  const baseURL = process.env.PROCEDURE_URL || 'http://127.0.0.1:8102';
  const api = await request.newContext({baseURL});
  const browser = await chromium.launch({executablePath: process.env.CHROMIUM_PATH});
  try {
    const conversation = randomUUID();
    const device = session => ({
      'X-Assistant-Session': session,
      'X-Procedure-Conversation': conversation,
    });
    const first = device(randomUUID());
    const second = device(randomUUID());
    const pair = await api.post('/procedure/pair', {headers: first});
    assert.equal(pair.status(), 200);
    const {token} = await pair.json();
    const voice = async (data, headers = first) => {
      const result = await api.post('/procedure/voice', {headers, data});
      assert.equal(result.status(), 204);
    };

    const page = await browser.newPage({baseURL, viewport: {width: 1320, height: 900}});
    const writes = [];
    let polls = 0;
    page.on('request', req => {
      if (req.method() !== 'GET') writes.push(req.method());
      if (new URL(req.url()).pathname === '/procedure/state') polls++;
    });
    await page.goto('/procedure/#pair=' + randomUUID());
    const connection = page.locator('#connection');
    await connection.filter({hasText: 'اعتبار پیوند همراه پایان یافته است'}).waitFor();
    assert.match(await connection.innerText(), /همراه مرورگر.*پیوند تازه/);
    await page.waitForTimeout(1100); // Several normal polling intervals must pass without a retry.
    assert.equal(polls, 1);

    let unavailable = true;
    await page.route('**/procedure/state', async route => {
      // An unrelated 404 should retry instead of invalidating a valid pairing.
      if (unavailable) await route.fulfill({status: 404, json: {detail: 'Not Found'}});
      else await route.continue();
    });
    await page.evaluate(fresh => { location.hash = 'pair=' + fresh; }, token);
    await connection.filter({hasText: 'در حال تلاش دوباره'}).waitFor();
    unavailable = false;
    await connection.filter({hasText: 'همراه گفت‌وگوی اندروید'}).waitFor();
    assert.ok(polls >= 3);
    assert.equal(await page.locator('html').getAttribute('dir'), 'rtl');
    assert.deepEqual(
      await page.locator('.studio-panel').evaluate(panel => [panel.offsetWidth, panel.offsetHeight]),
      [650, 832],
    );
    await voice({phase: 'recording'});
    await page.locator('[data-phase=recording][aria-current=step]').waitFor();
    assert.match(await page.locator('#timer').innerText(), /۰۱:۰۰/);
    await page.waitForFunction(() => parseFloat(document.querySelector('#audio-fill').style.width) > 0);
    await voice({phase: 'discarded'});
    await page.locator('#events li').filter({hasText: 'ضبط کنار گذاشته شد'}).waitFor();
    await page.locator('[data-phase=idle][aria-current=step]').waitFor();
    await voice({phase: 'transcript', text: 'کد ۰۱۲ و انقضا ۰۸/۱۴۰۷'});
    await voice({phase: 'transcript', text: 'گفت‌وگوی دوم'}, second);
    await page.locator('#transcript').filter({hasText: 'کد ۰۱۲ و انقضا ۰۸/۱۴۰۷'}).waitFor();
    assert.equal(await page.getByText('گفت‌وگوی دوم', {exact: true}).count(), 0);
    assert.equal(await page.locator('#events time[datetime]').count(), 3);
    assert.deepEqual(writes, []);
    if (process.env.PROCEDURE_SCREENSHOT) await page.screenshot({path: process.env.PROCEDURE_SCREENSHOT});
    console.log('PASS expired pairing stops polling, a fresh link reconnects, and an unrelated 404 retries');
    console.log('PASS RTL Studio render, one-minute mic countdown, discarded recording, exact transcript, timestamps and pairing isolation');
  } finally {
    await browser.close();
    await api.dispose();
  }
}

run().catch(error => { console.error(error); process.exitCode = 1; });
