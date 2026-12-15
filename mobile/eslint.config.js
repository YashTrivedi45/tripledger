// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');
const prettierRecommended = require('eslint-plugin-prettier/recommended');

module.exports = defineConfig([
  expoConfig,
  prettierRecommended,
  {
    ignores: ['dist/*', 'coverage/*', '.expo/*'],
  },
  {
    rules: {
      // Money must never go through JS floating point: forbid parseFloat/Number() on amounts by convention,
      // and flag accidental number coercion helpers.
      'no-restricted-globals': [
        'error',
        { name: 'parseFloat', message: 'Use decimal.js / src/lib/money.ts for amounts.' },
      ],
    },
  },
]);
