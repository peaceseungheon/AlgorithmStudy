module.exports = {
  root: true,
  env: { browser: true, es2022: true },
  extends: [
    'eslint:recommended',
    'plugin:@typescript-eslint/recommended',
    'plugin:react-hooks/recommended',
  ],
  parser: '@typescript-eslint/parser',
  parserOptions: { ecmaVersion: 'latest', sourceType: 'module' },
  plugins: ['@typescript-eslint', 'react-refresh'],
  ignorePatterns: ['dist', 'node_modules', '*.config.*', 'src/lib/types.ts'],
  rules: {
    '@typescript-eslint/no-explicit-any': 'error',
    '@typescript-eslint/no-unused-vars': ['warn', { argsIgnorePattern: '^_' }],
    'react-refresh/only-export-components': 'off',
    'no-restricted-imports': [
      'error',
      {
        paths: [
          {
            name: 'monaco-editor',
            message: 'CodeEditor.tsx is the sole monaco import site.',
          },
          {
            name: '@monaco-editor/react',
            message: 'CodeEditor.tsx is the sole monaco import site.',
          },
        ],
      },
    ],
  },
  overrides: [
    {
      files: ['src/features/attempts/components/CodeEditor.tsx'],
      rules: {
        'no-restricted-imports': 'off',
      },
    },
  ],
};
