import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test('an operator corrects a consumed attestation and recovers an interrupted queue submission', async ({ page }) => {
  const email = process.env.VERIFI_DEMO_EMAIL;
  const password = process.env.VERIFI_DEMO_PASSWORD;
  if (!email || !password) throw new Error('Set the local test account credentials.');
  const surname = 'Authorization-' + randomUUID().slice(0, 8);
  await page.goto('/');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'New screening request' }).click();
  await page.getByRole('button', { name: 'Add a new applicant' }).click();
  await page.getByLabel('First name').fill('Fictional');
  await page.getByLabel('Last name').fill(surname);
  await page.getByLabel('Email address').fill(surname.toLowerCase() + '@example.test');
  await page.getByRole('button', { name: 'Save applicant' }).click();
  await page.getByRole('button', { name: 'Continue to package' }).click();
  const choice = page.getByRole('radio').first();
  await choice.check();
  const packageAssignmentId = await choice.getAttribute('value');
  await page.getByRole('button', { name: 'Continue to authorization' }).click();

  let historyAvailable = false;
  await page.route('**/api/applicants/*/consents', async route => {
    if (route.request().method() === 'GET' && !historyAvailable) {
      await route.fulfill({ status: 503, json: { message: 'Simulated history interruption' } });
    } else {
      await route.continue();
    }
  });
  await page.getByLabel('Authorization reference').fill('Fictional prior ' + surname);
  await page.getByRole('checkbox', { name: /I attest/ }).check();
  const savedConsent = page.waitForResponse(response =>
    /\/consents$/.test(response.url()) && response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Save authorization and review' }).click();
  const consent = await (await savedConsent).json();
  const { csrfToken } = await (await page.request.get('/api/session')).json();

  // A second tab queues the same evidence first. The first tab must return to the form.
  const otherOrder = await page.request.post('/api/orders', {
    headers: { 'X-CSRF-TOKEN': csrfToken },
    data: { requestId: randomUUID(), applicantId: consent.applicantId, consentId: consent.id, packageAssignmentId },
  });
  expect(otherOrder.status()).toBe(201);
  await page.getByRole('button', { name: 'Queue screening request' }).click();
  await expect(page.getByText('Record your own current authorization attestation for this request.')).toBeVisible();
  await expect(page.getByRole('checkbox', { name: /I attest/ })).not.toBeChecked();
  await expect(page.getByLabel('Authorization reference')).toHaveValue('');
  historyAvailable = true;
  await page.getByRole('button', { name: 'Reload prior references' }).click();
  await page.getByText('Previously recorded references for this purpose').click();
  await expect(page.getByText('Fictional prior ' + surname, { exact: true })).toBeVisible();

  await page.getByLabel('Authorization reference').fill('Fictional new ' + surname);
  await page.getByRole('checkbox', { name: /I attest/ }).check();
  await page.getByRole('button', { name: 'Save authorization and review' }).click();
  let firstSubmission: string | null = null;
  await page.route('**/api/orders', async route => {
    if (route.request().method() === 'POST' && firstSubmission === null) {
      firstSubmission = route.request().postData();
      expect((await route.fetch()).status()).toBe(201);
      await route.abort('failed');
    } else {
      await route.continue();
    }
  });
  await page.getByRole('button', { name: 'Queue screening request' }).click();
  await expect(page.getByRole('button', { name: 'Retry same request' })).toBeVisible();
  await page.reload();
  const replayedOrder = page.waitForResponse(response =>
    new URL(response.url()).pathname === '/api/orders' && response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Retry same request' }).click();
  const replay = await replayedOrder;
  expect(replay.status()).toBe(200);
  expect(replay.request().postData()).toBe(firstSubmission);
  await expect(page.getByText(/Request saved and queued locally/i)).toBeVisible();
  await page.getByRole('searchbox').fill(surname);
  await expect(page.getByRole('button', { name: 'Fictional ' + surname, exact: true })).toHaveCount(2);
});
