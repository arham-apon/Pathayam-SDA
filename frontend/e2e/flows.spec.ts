import { expect, test, type Page } from "@playwright/test";

const PASSWORD = "Passw0rd!";
const RIDER = { email: "nusrat@example.com", password: PASSWORD };
const DRIVER = { email: "rakib@example.com", password: PASSWORD };
const MOCK = process.env.NEXT_PUBLIC_API_BASE ?? "http://localhost:8090";

// The mock's state is process-global and these flows mutate it — accepting an offer
// consumes it. Reset before each test so the order they run in cannot matter.
test.beforeEach(async ({ request }) => {
  await request.post(`${MOCK}/__test__/reset`);
});

async function signIn(page: Page, who: { email: string; password: string }) {
  await page.goto("/login");
  await page.getByLabel("Email").fill(who.email);
  await page.getByLabel("Password").fill(who.password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page).not.toHaveURL(/\/login$/);
}

test.describe("rider", () => {
  test("registers, signs in and requests a ride that goes pending", async ({ page }) => {
    const unique = `rider${Date.now()}@example.com`;

    await page.goto("/register");
    await page.getByLabel("Full name").fill("Test Rider");
    await page.getByLabel("Email").fill(unique);
    await page.getByLabel("Phone").fill("+8801711000099");
    await page.getByLabel("Password").fill(PASSWORD);
    await page.getByRole("button", { name: "Create account" }).click();
    await expect(page).toHaveURL(/\/login$/);

    // The mock only issues tokens for its seeded accounts, so the ride flow runs as a
    // seeded rider from here.
    await signIn(page, RIDER);
    await expect(page).toHaveURL(/\/rider$/);

    await expect(page.getByText(/^BDT /).first()).toBeVisible();
    await page.getByRole("button", { name: "Request ride" }).click();
    await expect(page.getByText("Searching for a driver…")).toBeVisible();
  });

  test("shows ride history with formatted money and no float artefacts", async ({ page }) => {
    await signIn(page, RIDER);
    await page.goto("/rider/trips");

    const table = page.getByRole("table");
    await expect(table).toBeVisible();
    const fares = await table.locator("tbody tr td:nth-child(4)").allInnerTexts();
    expect(fares.length).toBeGreaterThan(0);
    for (const fare of fares) {
      expect(fare).toMatch(/^BDT [\d,]+\.\d{2}$/);
      expect(fare).not.toMatch(/\d{5,}/); // 244.6000000000001 would trip this
    }
  });

  test("D48: the rider page is usable at 375px with no horizontal scroll", async ({ page }) => {
    await page.setViewportSize({ width: 375, height: 812 });
    await signIn(page, RIDER);
    await page.goto("/rider");
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();

    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(overflow).toBeLessThanOrEqual(1);
  });
});

test.describe("driver", () => {
  test("goes available, sees an offer with a countdown and accepts it", async ({ page }) => {
    await signIn(page, DRIVER);
    await expect(page).toHaveURL(/\/driver$/);

    const toggle = page.getByRole("switch");
    if ((await toggle.getAttribute("aria-checked")) !== "true") await toggle.click();
    await expect(toggle).toHaveAttribute("aria-checked", "true");

    const offer = page.getByRole("article").filter({ hasText: "New ride offer" });
    await expect(offer).toBeVisible();
    await expect(offer.getByRole("timer")).toBeVisible();

    await offer.getByRole("button", { name: "Accept" }).click();
    await expect(page).toHaveURL(/\/driver\/trip\//);
    await expect(page.getByRole("heading", { name: "Current trip" })).toBeVisible();
  });

  test("earnings show the 80/20 split", async ({ page }) => {
    await signIn(page, DRIVER);
    await page.goto("/driver/earnings");
    await expect(page.getByText("You keep (80%)")).toBeVisible();
    await expect(page.getByText("Platform (20%)")).toBeVisible();
    await expect(page.getByText(/^BDT /).first()).toBeVisible();
  });
});

test.describe("assistant", () => {
  test("answers a policy question and renders an expandable citation chip", async ({ page }) => {
    // The RAG service needs an ANTHROPIC_API_KEY and costs money per call, so the SSE
    // response is served here instead. Everything downstream of the wire — framing,
    // the reducer, the chips — is the real code path in a real browser.
    await page.route("**/assistant/chat/stream", async (route) => {
      const citation = {
        index: 1,
        title: "Cancellation Policy",
        headingPath: "Cancellation Policy > Fees",
        source: "corpus/cancellation-policy.md",
        snippet: "A cancellation fee of BDT 30.00 applies once the driver has arrived.",
        vectorRank: 1,
        keywordRank: 2,
        fusedScore: 0.0325,
      };
      await route.fulfill({
        status: 200,
        headers: { "Content-Type": "text/event-stream", "Cache-Control": "no-cache" },
        body:
          'event: start\ndata: {"conversationId":"11111111-1111-4111-8111-111111111111","messageId":"22222222-2222-4222-8222-222222222222"}\n\n' +
          `event: retrieval\ndata: ${JSON.stringify({ citations: [citation] })}\n\n` +
          'event: token\ndata: {"text":"The cancellation fee is BDT 30.00, charged only after the driver arrives [1]."}\n\n' +
          'event: done\ndata: {"stopReason":"end_turn","usage":{},"toolCalls":[]}\n\n',
      });
    });

    await signIn(page, RIDER);
    await page.getByRole("button", { name: "Ask Pathayam" }).click();
    await page.getByLabel("Your question").fill("what is the cancellation fee?");
    await page.getByRole("button", { name: "Send", exact: true }).click();

    await expect(page.getByText(/The cancellation fee is BDT 30\.00/)).toBeVisible();

    const chip = page.getByRole("button", { name: /Cancellation Policy/ });
    await expect(chip).toBeVisible();
    await chip.click();
    await expect(page.getByText(/A cancellation fee of BDT 30\.00 applies/)).toBeVisible();
  });
});
