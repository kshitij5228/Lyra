import { cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [
    cloudflareTest({
      wrangler: { configPath: "./wrangler.toml" },
      miniflare: {
        bindings: {
          JAM_TOKEN_SECRET: "lyra-test-jam-hmac-secret-at-least-32-chars",
        },
      },
    }),
  ],
  test: {
    include: ["src/jam/**/*.test.ts"],
  },
});
