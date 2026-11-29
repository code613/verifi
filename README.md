# Verifi

A React and TypeScript portal backed by Spring Boot, Spring Security, Spring Data JPA, and PostgreSQL. Flyway builds the database from an empty PostgreSQL instance. The local application makes no screening-provider requests.

## Run the local portal

Install Docker with Compose and start its engine. From the repository root, run these commands in PowerShell.

```powershell
.\scripts\Initialize-Local.ps1
docker compose up --build -d --wait
```

Open **http://localhost:5180**. Sign in with `VERIFI_DEMO_EMAIL` and `VERIFI_DEMO_PASSWORD` from the git-ignored `.env` next to this file. The initialization script generates different random passwords for the database and the local user. It preserves an existing `.env`. Alternatively, copy `.env.example` to `.env` and supply your own unique credentials. Choose a demo password between 12 and 72 UTF-8 bytes. On first startup Spring provisions the demo account, company, and package assignments when both the local profile and demo setting are enabled. Changing the password in the file does not change an existing account.

Both published ports bind to the loopback interface. Use `VERIFI_WEB_PORT` and `VERIFI_DB_PORT` in `.env` to choose different host ports if needed. `docker compose stop` stops the application and keeps the PostgreSQL volume.

## Try a screening request

1. Sign in as the local operator. Use a fictional applicant for this walkthrough.
2. Choose **New screening request**, create or select an applicant, and select an assigned package.
3. Enter a reference for the applicant's authorization and attest that it applies to this applicant and screening purpose. This captures the operator's statement. Verification or storage of the signed document is a separate workflow.
4. Submit and open the order in the list. **Queued** means saved in this portal, awaiting provider submission. A retry of the same request returns the same order.

Business behavior lives in Java services. PostgreSQL enforces relationships, tenant consistency, and uniqueness. React sends same-origin requests to `/api`; Spring validates the session and CSRF token. Each user belongs to one organization in this version. The local client administrator and member may prepare orders for their own company.

## Try the six pending workflows in a local sandbox

The [screen reference](docs/verifi-portal-screens.pdf) shows 12 states of the original staff workflow. Screens 01–04 cover sign-in, Orders and selecting or adding an applicant. Screens 05–08 cover package selection, authorization, review and queue confirmation. Screens 09–12 show order details, search, earlier references and sign-out. Page 3 of the [guide](docs/verifi-portal-guide.pdf) separately lists six workflows that the first release deferred. At that point navigation exposed Orders and New request, the database accepted only the queued status, and packages and credentials came from startup provisioning.

From a fresh worktree, initialize the sandbox with the following PowerShell commands. For a new `.env`, the switch generates credentials and a unique Compose project name, creates settings for separate loopback ports, and enables the sandbox. Compose gives the project its own PostgreSQL volume. Subsequent runs reuse that worktree's settings.

```powershell
.\scripts\Initialize-Local.ps1 -Sandbox
docker compose up --build -d --wait
```

Open **http://127.0.0.1:55180** and sign in with this copy's demo credentials. A client administrator sees these pages alongside Orders and New request.

| Workflow | Try it in the portal |
| --- | --- |
| Applicant invitations | In **Applicant intake**, issue a link for an `@example.invalid` address. Open it in another browser session and enter a fictional name. Refresh intake or start a request to select that applicant. Links expire after 24 hours and can be revoked. |
| Signed-file upload | In **Applicant intake**, download the supplied fictional signed PDF and upload it for an applicant and purpose. Download the saved file or choose **Use sample file reference** in the authorization step. The operator must still attest for each new order. |
| Provider submission | Queue an order, open **Provider simulation**, select **Simulate submission**, then **Complete simulation**. The persisted simulation is independent of the actual order, which stays queued locally. |
| Completed reports | In **Sample reports**, open a completed simulation to see its fixed fictional result and order reference. |
| Billing | **Billing preview** shows one no-charge entry per simulated submission, including its order reference and time. |
| User management | In **Company users**, create, disable or re-enable a demo member of your company. Sign in as that member to prepare requests. Disabling the member revokes their existing sessions. |

**Package assignments** controls the two local demo packages available to the requesting company. Unassigning a package removes it from new requests and preserves existing orders. New orders require current attestation by the requesting operator. Repeat submissions with the same request ID recover the saved order after a lost response.

The local Spring profile and the sandbox switch are both required. Sandbox administrative actions are restricted to the signed-in client administrator's company. Applicant links can only submit their own intake form. The local adapter performs no external searches, sends no mail, and creates no payment or production report.

## Develop and test

The backend requires JDK 21 or later and Docker for the PostgreSQL integration tests. The frontend uses Node 22.12+ or a compatible newer release. Use the Maven wrapper so a separate Maven install is unnecessary.

```powershell
cd backend
.\mvnw.cmd verify
cd ..\frontend
npm ci
npm test
npm run build
```

To develop with hot reload, start the database with `docker compose up -d db`. Export `VERIFI_DB_PASSWORD` from the local settings into the backend process. For the seeded account also export the demo settings and set `SPRING_PROFILES_ACTIVE=local`. Start Spring with `.\mvnw.cmd spring-boot:run` from `backend` and run `npm run dev` from `frontend`. Vite proxies `/api` to the backend at `localhost:8080`. If the database runs on another port, set `VERIFI_DB_URL` accordingly.

With the Compose portal running, the browser test signs in, creates a fictional applicant and order, reloads to check persistence, and signs out. A second test changes the applicant on a mobile-size screen and checks that the earlier consent clears. Run these commands from `frontend` with Node 22.12+.

```powershell
$env:PLAYWRIGHT_SKIP_BROWSER_GC = '1'
npx playwright install chromium --only-shell
node --env-file=../.env ./node_modules/@playwright/test/cli.js test
```

The browser test defaults to port 5180. Set `VERIFI_TEST_BASE_URL` if your local port differs.

## Product decisions

The [owner's decision log](docs/owner-questions.md) tracks launch purposes, company packages and prices, staff versus applicant entry, paid-order authority, platform and company roles, MFA and recovery, consent custody and retention, report access and release, customer-facing statuses, billing and credits, and migration. The sandbox uses fictional fixtures and local role restrictions. Production provider dispatch and callbacks, signed-document custody, report release, invoicing, account provisioning, MFA, recovery and data migration need their corresponding owner decisions or integration details.
