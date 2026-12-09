import fs from "node:fs";
import readline from "node:readline";
import { chromium } from "playwright";
import AxeBuilder from "@axe-core/playwright";

const launchOptions = { headless: true };
if (process.env.PLAYWRIGHT_EXECUTABLE_PATH) {
  launchOptions.executablePath = process.env.PLAYWRIGHT_EXECUTABLE_PATH;
} else if (fs.existsSync("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")) {
  launchOptions.channel = "chrome";
}

let browser = null;
let context = null;
let page = null;
let lastApiKpis = null;

async function ensurePage() {
  if (!browser) {
    browser = await chromium.launch(launchOptions);
  }
  if (!context) {
    lastApiKpis = null;
    context = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    page = await context.newPage();
    page.on("response", async (resp) => {
      try {
        if (resp.url().includes("/open-finance/v1/dashboard/kpis") && resp.status() === 200) {
          lastApiKpis = await resp.json();
        }
      } catch {
        // ignore parse errors on non-json responses
      }
    });
  }
  return page;
}

async function readDashboardSnapshot(consentId) {
  const p = await ensurePage();
  const bodyText = await p.locator("body").innerText();
  const consentRows = await p.locator("[data-consent-id]").evaluateAll((els) =>
    els.map((el) => ({
      consentId: el.getAttribute("data-consent-id") || "",
      text: el.textContent || "",
      status: el.querySelector("[data-consent-status]")?.textContent?.trim() || "",
      remainingCap: el.querySelector("[data-consent-remaining-cap]")?.textContent?.trim() || ""
    }))
  );
  const kpiRead = async (key) => {
    const loc = p.locator(`[data-kpi="${key}"]`);
    return (await loc.count()) > 0 ? (await loc.first().innerText()).trim() : "";
  };
  const targetRow = consentId ? consentRows.find((r) => r.consentId === consentId) || null : null;
  return {
    currentUrl: p.url(),
    bodyText,
    consentRows,
    targetRow,
    kpis: {
      consentVolume: await kpiRead("consent-volume"),
      revocationRate: await kpiRead("revocation-rate"),
      paymentTelemetry: await kpiRead("payment-telemetry")
    }
  };
}

async function openUnauthenticated(uiBaseUrl) {
  if (context) {
    await context.close();
    context = null;
    page = null;
  }
  const p = await ensurePage();
  await p.goto(uiBaseUrl, { waitUntil: "networkidle", timeout: 15000 });
  const hasUserInput = (await p.locator('input[name="username"], #username').count()) > 0;
  const hasPassInput = (await p.locator('input[name="password"], #password').count()) > 0;
  return {
    currentUrl: p.url(),
    hasLoginForm: hasUserInput && hasPassInput
  };
}

async function submitLogin({ username, password, uiBaseUrl }) {
  const p = await ensurePage();
  await p.locator('input[name="username"], #username').first().fill(username);
  await p.locator('input[name="password"], #password').first().fill(password);
  await Promise.all([
    p.waitForURL((url) => url.href.startsWith(uiBaseUrl) && !url.pathname.startsWith("/oauth2/"), {
      timeout: 15000
    }),
    p.locator('button[type="submit"]').first().click()
  ]);
  await p.waitForSelector('[data-testid="dashboard-ready"], [data-kpi="consent-volume"]', { timeout: 15000 });
  await p.waitForLoadState("networkidle");
  return readDashboardSnapshot(null);
}

async function handleCommand(msg) {
  switch (msg.cmd) {
    case "open_unauthenticated": {
      return { ok: true, ...(await openUnauthenticated(msg.uiBaseUrl)) };
    }
    case "submit_login": {
      return { ok: true, ...(await submitLogin(msg)) };
    }
    case "login_full": {
      const unauth = await openUnauthenticated(msg.uiBaseUrl);
      if (!unauth.currentUrl.includes("code_challenge_method=S256")) {
        throw new Error(`Expected PKCE S256 OIDC redirect before login, got ${unauth.currentUrl}`);
      }
      const snap = await submitLogin(msg);
      return { ok: true, redirectUrl: unauth.currentUrl, ...snap };
    }
    case "get_dashboard_snapshot": {
      return { ok: true, ...(await readDashboardSnapshot(msg.consentId || null)) };
    }
    case "check_viewports_and_axe": {
      const p = await ensurePage();
      const kpiRespPromise = p
        .waitForResponse((r) => r.url().includes("/open-finance/v1/dashboard/kpis") && r.status() === 200, {
          timeout: 10000
        })
        .catch(() => null);
      await p.reload({ waitUntil: "networkidle", timeout: 15000 }).catch(async () => {
        await p.goto(msg.uiBaseUrl, { waitUntil: "domcontentloaded", timeout: 15000 });
      });
      await kpiRespPromise;
      await p.waitForSelector('[data-kpi="consent-volume"]', { timeout: 15000 });
      const results = [];
      for (const vp of msg.viewports) {
        await p.setViewportSize({ width: vp.width, height: vp.height });
        await p.waitForTimeout(150);
        const overflow = await p.evaluate(() => ({
          scrollWidth: document.documentElement.scrollWidth,
          innerWidth: window.innerWidth
        }));
        const snap = await readDashboardSnapshot(null);
        const axe = await new AxeBuilder({ page: p })
          .withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa"])
          .analyze();
        const criticalViolations = (axe.violations || []).filter((v) => v.impact === "critical");
        results.push({
          viewport: `${vp.width}x${vp.height}`,
          scrollWidth: overflow.scrollWidth,
          innerWidth: overflow.innerWidth,
          kpis: snap.kpis,
          criticalCount: criticalViolations.length,
          criticalIds: criticalViolations.map((v) => v.id)
        });
      }
      return { ok: true, results, apiKpis: lastApiKpis };
    }
    case "pay_in_ui": {
      const p = await ensurePage();
      const select = p.locator('select[name="consentId"], [data-testid="payment-consent-select"]').first();
      await select.selectOption(msg.consentId);
      await p.locator('input[name="amount"]').first().fill(String(msg.amount));
      await p.locator('input[name="payeeName"]').first().fill(String(msg.payeeName));
      await p
        .locator('[data-testid="payment-form"] button[type="submit"], button[data-testid="submit-payment"]')
        .first()
        .click();
      await p.waitForFunction(
        () => {
          const st = document.querySelector('[data-testid="payment-status"]')?.textContent?.trim();
          const al = document.querySelector('[role="alert"]')?.textContent?.trim();
          return Boolean((st && st.length > 0 && st !== "Submitting") || (al && al.length > 0));
        },
        null,
        { timeout: 15000 }
      );
      await p.waitForLoadState("networkidle").catch(() => {});
      const statusLoc = p.locator('[data-testid="payment-status"]');
      const alertLoc = p.locator('[role="alert"]');
      const paymentStatus = (await statusLoc.count()) > 0 ? (await statusLoc.first().innerText()).trim() : "";
      const alertText = (await alertLoc.count()) > 0 ? (await alertLoc.first().innerText()).trim() : "";
      const snap = await readDashboardSnapshot(msg.consentId);
      return { ok: true, paymentStatus, alertText, ...snap };
    }
    case "revoke_in_ui": {
      const p = await ensurePage();
      const row = p.locator(`[data-consent-id="${msg.consentId}"]`).first();
      await row.getByRole("button", { name: /revoke/i }).click();
      const confirmBtn = p.locator('[data-testid="confirm-revoke"]');
      if ((await confirmBtn.count()) > 0) {
        await confirmBtn.first().click();
      }
      await p.waitForFunction(
        (cid) => {
          const el = document.querySelector(`[data-consent-id="${cid}"] [data-consent-status]`);
          return el && /revoked/i.test(el.textContent || "");
        },
        msg.consentId,
        { timeout: 15000 }
      );
      await p.waitForLoadState("networkidle").catch(() => {});
      return { ok: true, ...(await readDashboardSnapshot(msg.consentId)) };
    }
    case "close": {
      if (context) {
        await context.close();
        context = null;
        page = null;
      }
      if (browser) {
        await browser.close();
        browser = null;
      }
      return { ok: true };
    }
    default:
      throw new Error(`Unknown driver command: ${msg.cmd}`);
  }
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
rl.on("line", async (line) => {
  const trimmed = line.trim();
  if (!trimmed) return;
  try {
    const req = JSON.parse(trimmed);
    const res = await handleCommand(req);
    process.stdout.write(`${JSON.stringify(res)}\n`);
    if (req.cmd === "close") {
      process.exit(0);
    }
  } catch (err) {
    process.stdout.write(`${JSON.stringify({ ok: false, error: err?.message || String(err) })}\n`);
  }
});
