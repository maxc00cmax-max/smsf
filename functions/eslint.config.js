// ESLint flat config for the Cloud Functions package.
// Node 20, CommonJS, no TypeScript. Run with `npm run lint` (CI runs the same).
const js = require("@eslint/js");
const globals = require("globals");

module.exports = [
  { ignores: ["node_modules/**"] },
  js.configs.recommended,
  {
    // .mjs: the one-shot migration scripts under scripts/.
    files: ["**/*.js", "**/*.mjs"],
    languageOptions: {
      ecmaVersion: 2023,
      sourceType: "commonjs",
      globals: { ...globals.node },
    },
    rules: {
      // Unused arguments before the last used one are a real bug; unused catch
      // bindings are not (older call sites rely on `catch (e)`).
      "no-unused-vars": ["error", { args: "after-used", caughtErrors: "none" }],
      eqeqeq: ["error", "smart"],
      "no-var": "error",
      "prefer-const": "error",
      "no-throw-literal": "error",
      "no-console": "off",
    },
  },
];
