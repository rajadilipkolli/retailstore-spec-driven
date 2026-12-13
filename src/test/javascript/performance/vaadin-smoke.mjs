import { chromium } from "playwright";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";

const [baseUrl, outputDirectory] = process.argv.slice(2);
if (!baseUrl || !outputDirectory) {
  throw new Error("Usage: vaadin-smoke.mjs <baseUrl> <outputDirectory>");
}

const reportDirectory = join(outputDirectory, "playwright");
await mkdir(reportDirectory, { recursive: true });

const browser = await chromium.launch({ headless: true });
const context = await browser.newContext({ viewport: { width: 1920, height: 1080 } });
const page = await context.newPage();
const consoleErrors = [];
const pageErrors = [];
const routes = [];

page.on("console", (message) => {
  if (message.type() === "error") {
    consoleErrors.push(message.text());
  }
});
page.on("pageerror", (error) => pageErrors.push(error.message));

await context.tracing.start({ screenshots: true, snapshots: true, sources: true });

try {
  await visit("/login", "login");
  await page.getByRole("textbox", { name: "Email" }).fill("perf-admin@example.test");
  await page.getByLabel("Password", { exact: true }).fill("Performance123!");
  await page.locator("form").evaluate((form) => form.requestSubmit());
  await page.waitForURL((url) => url.pathname === "/dashboard");
  await assertHealthy("dashboard");

  await visit("/dashboard", "dashboard");
  await visit("/products", "products");
  await visit("/suppliers", "suppliers");
  await visit("/alerts", "alerts");
  await visit("/admin/account-approvals", "account-approvals");
  await verifyStockAdjustmentForm();

  await page.setViewportSize({ width: 390, height: 844 });
  await visit("/admin/account-approvals", "account-approvals-mobile");
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth > innerWidth);
  if (overflow) {
    throw new Error("Mobile account approval route has horizontal overflow.");
  }
  await page.setViewportSize({ width: 1920, height: 1080 });

  if (consoleErrors.length > 0 || pageErrors.length > 0) {
    throw new Error(
      `Browser errors detected: ${JSON.stringify({ consoleErrors, pageErrors })}`,
    );
  }

  const summary = {
    passed: true,
    baseUrl,
    routes,
    consoleErrors: 0,
    pageErrors: 0,
    mobileOverflow: false,
  };
  await writeFile(join(reportDirectory, "summary.json"), JSON.stringify(summary, null, 2));
} catch (error) {
  await page.screenshot({
    path: join(reportDirectory, "failure.png"),
    fullPage: true,
  });
  await writeFile(
    join(reportDirectory, "summary.json"),
    JSON.stringify(
      {
        passed: false,
        baseUrl,
        routes,
        consoleErrors,
        pageErrors,
        error: error instanceof Error ? error.message : String(error),
      },
      null,
      2,
    ),
  );
  throw error;
} finally {
  await context.tracing.stop({
    path: join(reportDirectory, "trace.zip"),
  });
  await browser.close();
}

async function visit(path, name) {
  await page.goto(new URL(path, baseUrl).toString(), { waitUntil: "domcontentloaded" });
  await assertHealthy(name);
  await page.screenshot({
    path: join(reportDirectory, `${name}.png`),
    fullPage: true,
  });
  routes.push(path);
}

async function assertHealthy(name) {
  const role = (type, label) => page.getByRole(type, { name: label, exact: true });
  const approval = [
    "Pending Accounts",
    role("textbox", "Search email or requested role"),
    role("button", "Approve selected"),
    role("button", "Deny selected"),
    page.getByLabel("Sort by Requested roles", { exact: true }),
  ];
  const readiness = {
    login: [
      "Log in",
      role("textbox", "Email"),
      page.getByLabel("Password", { exact: true }),
      role("button", "Log in"),
      role("link", "Create an account"),
    ],
    dashboard: ["Inventory Dashboard", page.getByRole("link", { name: /^Total products/ })],
    products: ["Product Catalog", page.locator("vaadin-grid")],
    suppliers: ["Suppliers", role("textbox", "Search suppliers")],
    alerts: ["Low-Stock Alerts", role("link", "Alert history")],
    "account-approvals": approval,
    "account-approvals-mobile": approval,
    stock: ["Stock Tracking", role("textbox", "Search SKU or product name")],
    "stock-adjustment-form": [
      "Adjust stock",
      page.getByLabel("Quantity", { exact: true }),
      role("button", "Submit adjustment"),
    ],
  };
  const [heading, ...controls] = readiness[name];
  await role("heading", heading).waitFor({ state: "visible" });
  for (const control of controls) {
    await control.waitFor({ state: "visible" });
  }
  const bodyText = await page.locator("body").innerText();
  if (
    bodyText.includes("Connection lost") ||
    bodyText.includes("Invalid server response") ||
    bodyText.includes("Internal Server Error")
  ) {
    throw new Error(`${name} did not initialize a healthy Vaadin UI.`);
  }
}

async function verifyStockAdjustmentForm() {
  await visit("/stock", "stock");
  const rows = page.getByRole("row");
  await rows.nth(1).click();
  const adjustmentLink = page.getByRole("link", { name: "Record stock change" });
  await adjustmentLink.waitFor();
  await adjustmentLink.click();
  await page.waitForURL((url) => url.pathname.endsWith("/adjust"));
  await assertHealthy("stock-adjustment-form");
  await page.screenshot({
    path: join(reportDirectory, "stock-adjustment-form.png"),
    fullPage: true,
  });
  routes.push(page.url());
}
