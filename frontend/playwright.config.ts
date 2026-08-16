import { resolve } from "node:path";

import { defineConfig, devices } from "@playwright/test";

// Playwright transpiles this config to CommonJS, so `__dirname` is available and
// `import.meta.url` is not.
const ragService = resolve(__dirname, "..", "services", "rag-service");

/**
 * The mock backend runs from the RAG service's virtualenv. Absolute, because Windows
 * `cmd` does not resolve a `../` path with forward slashes as an executable.
 * Override with MOCK_PYTHON.
 */
const mockPython =
  process.env.MOCK_PYTHON ??
  resolve(ragService, ".venv", process.platform === "win32" ? "Scripts/python.exe" : "bin/python");

export default defineConfig({
  testDir: "./e2e",
  timeout: 45_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  reporter: process.env.CI ? "line" : [["list"]],
  use: {
    baseURL: "http://localhost:3000",
    trace: "retain-on-failure",
  },
  projects: [
    { name: "desktop", use: { ...devices["Desktop Chrome"] } },
    // D48: the same flows must work at 375px with no horizontal scroll.
    { name: "mobile", use: { ...devices["Pixel 5"] } },
  ],
  webServer: [
    {
      command: `"${mockPython}" -m uvicorn mock_backend:app --port 8090`,
      cwd: ragService,
      url: "http://localhost:8090/health",
      reuseExistingServer: !process.env.CI,
      timeout: 60_000,
    },
    {
      command: "npm run dev",
      url: "http://localhost:3000/login",
      reuseExistingServer: !process.env.CI,
      timeout: 120_000,
      env: {
        NEXT_PUBLIC_API_BASE: "http://localhost:8090",
        // The mock backend has no /assistant routes. The assistant spec intercepts the
        // request anyway, but pointing it at the real service keeps the URL honest.
        NEXT_PUBLIC_ASSISTANT_BASE: "http://localhost:8000",
      },
    },
  ],
});
