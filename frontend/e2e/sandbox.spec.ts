import { expect, test, type Locator, type Page } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';

const employment = 'Employment screening (local demo)';

async function signIn(page: Page, email: string, password: string) {
  await page.goto('/');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Orders', exact: true })).toBeVisible();
}

async function navigate(page: Page, fragment: string) {
  await page.getByRole('navigation', { name: 'Main navigation' }).locator(`a[href="#${fragment}"]`).click();
}

async function selectApplicant(select: Locator, name: string) {
  const option = select.locator('option').filter({ hasText: name });
  await expect(option).toHaveCount(1);
  const value = await option.getAttribute('value');
  if (!value) throw new Error('Applicant option has no ID');
  await select.selectOption(value);
}

test('local sandbox joins applicant intake, evidence, orders, simulation and company administration', async ({ page: admin, browser, baseURL }) => {
  test.skip(process.env.VERIFI_SANDBOX_ENABLED !== 'true', 'Uses the opt-in local sandbox.');
  test.setTimeout(120_000);
  const email = process.env.VERIFI_DEMO_EMAIL;
  const password = process.env.VERIFI_DEMO_PASSWORD;
  if (!email || !password) throw new Error('Set credentials for the local sandbox administrator.');
  const key = randomUUID().slice(0, 8);
  const surname = 'Fixture-' + key;
  const applicantName = 'Rowan ' + surname;
  const applicantEmail = 'applicant.' + key + '@example.invalid';
  const memberEmail = 'member.' + key + '@example.invalid';
  const memberName = 'Test member ' + key;
  const memberPassword = randomUUID();
  const applicant = await browser.newContext({ baseURL });
  const member = await browser.newContext({ baseURL });
  try {
    await signIn(admin, email, password);
    await navigate(admin, 'users');
    await admin.getByLabel('Display name').fill(memberName);
    await admin.getByLabel('Demo email address').fill(memberEmail);
    await admin.getByLabel('Demo password').fill(memberPassword);
    await admin.getByRole('button', { name: 'Create demo member' }).click();
    const memberRow = admin.getByRole('row').filter({ hasText: memberEmail });
    await expect(memberRow).toBeVisible();
    await admin.reload();
    await expect(memberRow).toBeVisible();

    const memberPage = await member.newPage();
    await signIn(memberPage, memberEmail, memberPassword);
    const nav = memberPage.getByRole('navigation', { name: 'Main navigation' });
    for (const restricted of ['users', 'packages', 'intake', 'reports', 'billing', 'provider']) {
      await expect(nav.locator(`a[href="#${restricted}"]`)).toHaveCount(0);
    }
    expect((await memberPage.request.get('/api/sandbox/provider/orders')).status()).toBe(403);

    await navigate(admin, 'intake');
    await admin.getByLabel('Fictional applicant email').fill(applicantEmail);
    await admin.getByRole('button', { name: 'Create invitation' }).click();
    const intakeLink = admin.getByRole('link', { name: 'Open applicant form' });
    await expect(intakeLink).toBeVisible();
    const handoff = await intakeLink.getAttribute('href');
    if (!handoff) throw new Error('The invitation link is missing');
    const applicantPage = await applicant.newPage();
    await applicantPage.goto(new URL(handoff, admin.url()).href);
    await applicantPage.getByLabel('First name').fill('Rowan');
    await applicantPage.getByLabel('Last name').fill(surname);
    const submitDetails = applicantPage.getByRole('button', { name: 'Submit applicant details' });
    await applicant.clearCookies();
    const rejected = applicantPage.waitForResponse(response => new URL(response.url()).pathname === '/api/intake/public/complete');
    await submitDetails.click();
    expect((await rejected).status()).toBe(403);
    await expect(applicantPage.getByRole('alert')).toContainText('Your session was refreshed. Please retry the same request.');
    await expect(applicantPage.getByLabel('First name')).toHaveValue('Rowan');
    await expect(applicantPage.getByLabel('Last name')).toHaveValue(surname);
    await submitDetails.click();
    await expect(applicantPage.getByText('Applicant details saved', { exact: true })).toBeVisible();
    expect((await applicantPage.request.get('/api/orders')).status()).toBe(401);

    await admin.getByRole('button', { name: 'Refresh intake' }).click();
    await expect(admin.getByRole('row').filter({ hasText: applicantEmail })).toContainText(/completed/i);
    await selectApplicant(admin.getByRole('combobox', { name: 'Applicant', exact: true }), applicantName);
    await admin.getByRole('combobox', { name: 'Screening purpose', exact: true }).selectOption('EMPLOYMENT');
    const sampleDownload = admin.waitForEvent('download');
    await admin.getByRole('link', { name: 'Download sample PDF' }).click();
    const samplePath = await (await sampleDownload).path();
    if (!samplePath) throw new Error('The sample PDF download did not finish.');
    const sampleBytes = await readFile(samplePath);
    await admin.getByLabel('Sample authorization PDF').setInputFiles({
      name: 'sample-authorization.pdf', mimeType: 'application/pdf', buffer: sampleBytes,
    });
    await admin.getByRole('button', { name: 'Save sample file' }).click();
    const savedDownload = admin.waitForEvent('download');
    await admin.getByRole('link', { name: 'Download saved file' }).click();
    const savedPath = await (await savedDownload).path();
    if (!savedPath) throw new Error('The saved PDF download did not finish.');
    expect(await readFile(savedPath)).toEqual(sampleBytes);

    const packageRadio = memberPage.getByRole('radio', { name: /Employment screening/i });
    async function startRequest(page: Page) {
      await navigate(page, 'orders');
      await page.getByRole('button', { name: 'New screening request' }).click();
      await selectApplicant(page.getByRole('combobox', { name: 'Applicant', exact: true }), applicantName);
      await page.getByRole('button', { name: 'Continue to package' }).click();
      await expect(page.getByRole('heading', { name: /package/i })).toBeVisible();
    }

    await navigate(admin, 'packages');
    const packageRow = admin.getByRole('row').filter({ hasText: employment });
    await packageRow.getByRole('button', { name: 'Unassign', exact: true }).click();
    await expect(packageRow.getByRole('button', { name: 'Assign', exact: true })).toBeVisible();
    try {
      await startRequest(memberPage);
      await expect(packageRadio).toHaveCount(0);
      await expect(memberPage.getByRole('button', { name: 'Continue to authorization' })).toBeDisabled();
    } finally {
      await packageRow.getByRole('button', { name: 'Assign', exact: true }).click();
      await expect(packageRow.getByRole('button', { name: 'Unassign', exact: true })).toBeVisible();
    }

    await startRequest(admin);
    await admin.getByRole('radio', { name: /Employment screening/i }).check();
    await admin.getByRole('button', { name: 'Continue to authorization' }).click();
    await admin.getByRole('button', { name: 'Use sample file reference' }).click();
    const reference = await admin.getByLabel('Authorization reference').inputValue();
    expect(reference).not.toBe('');
    await admin.getByRole('checkbox').check();
    await admin.getByRole('button', { name: 'Save authorization and review' }).click();
    await expect(admin.getByRole('definition').filter({ hasText: reference })).toBeVisible();
    await admin.getByRole('button', { name: 'Queue screening request' }).click();
    await expect(admin.getByText(/Request saved and queued locally/i)).toBeVisible();

    await navigate(memberPage, 'orders');
    await memberPage.getByRole('button', { name: 'Refresh requests' }).click();
    const search = memberPage.getByRole('searchbox');
    await search.fill('NoSuchApplicant-' + key);
    await expect(memberPage.getByText('No matching requests')).toBeVisible();
    await search.fill(surname);
    const savedRow = memberPage.getByRole('row').filter({ hasText: applicantName });
    await expect(savedRow).toHaveCount(1);
    await savedRow.getByRole('button', { name: applicantName, exact: true }).click();
    await expect(memberPage.getByRole('dialog')).toContainText(employment);
    await memberPage.getByRole('button', { name: 'Back to orders' }).click();

    await startRequest(memberPage);
    await packageRadio.check();
    await memberPage.getByRole('button', { name: 'Continue to authorization' }).click();
    await memberPage.getByText('Previously recorded references for this purpose').click();
    await expect(memberPage.getByRole('listitem').filter({ hasText: reference })).toBeVisible();
    await expect(memberPage.getByRole('checkbox')).not.toBeChecked();
    await memberPage.getByRole('button', { name: 'Sign out' }).click();
    await expect(memberPage.getByText('You have signed out.')).toBeVisible();
    await memberPage.getByLabel('Email address').fill(memberEmail);
    await memberPage.getByLabel('Password', { exact: true }).fill(memberPassword);
    await memberPage.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(memberPage.getByRole('heading', { name: 'Orders', exact: true })).toBeVisible();

    await navigate(admin, 'provider');
    const simulationRow = admin.getByRole('row').filter({ hasText: applicantName });
    await simulationRow.getByRole('button', { name: 'Simulate submission' }).click();
    await expect(simulationRow.getByRole('button', { name: 'Complete simulation' })).toBeEnabled();
    await admin.reload();
    await simulationRow.getByRole('button', { name: 'Complete simulation' }).click();
    await expect(simulationRow).toContainText('Simulation complete');

    await navigate(admin, 'reports');
    await admin.getByRole('row').filter({ hasText: applicantName }).getByRole('button', { name: 'Open sample report' }).click();
    await expect(admin.getByRole('heading', { name: 'Sample report', exact: true })).toBeVisible();
    await expect(admin.getByText(/Fixture completed/)).toBeVisible();
    await admin.getByRole('button', { name: 'Close report' }).click();
    await navigate(admin, 'billing');
    await admin.reload();
    await expect(admin.getByRole('row').filter({ hasText: applicantName })).toContainText(/No charge/i);

    await navigate(admin, 'users');
    await memberRow.getByRole('button', { name: 'Disable', exact: true }).click();
    await expect(memberRow.getByRole('button', { name: 'Enable', exact: true })).toBeVisible();
    await memberPage.reload();
    await expect(memberPage.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible();
    expect((await memberPage.request.get('/api/orders')).status()).toBe(401);
  } finally {
    await member.close();
    await applicant.close();
  }
});

test('all sandbox administrator screens remain usable on a phone', async ({ page }) => {
  test.skip(process.env.VERIFI_SANDBOX_ENABLED !== 'true', 'Uses the opt-in local sandbox.');
  const email = process.env.VERIFI_DEMO_EMAIL;
  const password = process.env.VERIFI_DEMO_PASSWORD;
  if (!email || !password) throw new Error('Set credentials for the local sandbox administrator.');
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, email, password);
  const screens = [
    ['users', 'Company users'],
    ['packages', 'Package assignments'],
    ['intake', 'Applicant intake'],
    ['provider', 'Provider simulation'],
    ['reports', 'Sample reports'],
    ['billing', 'Billing preview'],
  ];
  for (const [fragment, title] of screens) {
    await test.step(title, async () => {
      await navigate(page, fragment);
      await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible();
      const activeLink = page.getByRole('navigation').locator('a[aria-current="page"]');
      await expect(activeLink).toBeInViewport();
      await expect(page.getByText(/^Loading (orders|intake|company users|package assignments)\./)).toHaveCount(0);
      const spills = await page.evaluate(() => {
        const width = document.documentElement.clientWidth;
        const overflowing: string[] = [];
        if (document.documentElement.scrollWidth > width + 1) overflowing.push('page');
        for (const element of document.querySelectorAll('main input, main select, main button, .table-scroll')) {
          if (element.closest('table')) continue; // Rows scroll inside their own container.
          const rect = element.getBoundingClientRect();
          if (rect.width && (rect.left < -1 || rect.right > width + 1)) {
            overflowing.push(element.tagName + ' ' + (element.getAttribute('type') ?? element.textContent?.trim()));
          }
        }
        return overflowing;
      });
      expect(spills, title + ' should fit within the page width').toEqual([]);
    });
  }
});
