import globals from 'globals';

export default [
  {
    ignores: ['node_modules/**', 'shubhstra-dashboard/**', 'shubhstra-reminder-service/**'],
  },
  {
    files: ['eslint.config.js', 'server.js', 'src/**/*.js', 'test/**/*.js', 'scripts/**/*.js'],
    languageOptions: {
      ecmaVersion: 'latest',
      sourceType: 'module',
      globals: globals.node,
    },
    rules: {
      'no-constant-condition': 'error',
      'no-undef': 'error',
      'no-unreachable': 'error',
      'valid-typeof': 'error',
    },
  },
];
