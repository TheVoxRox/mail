import path from 'node:path';
import js from '@eslint/js';
import svelte from 'eslint-plugin-svelte';
import { defineConfig, includeIgnoreFile } from 'eslint/config';
import globals from 'globals';
import ts from 'typescript-eslint';
import { loadConfig } from '@sveltejs/load-config';

/*
 * The Svelte config lives in vite.config.ts since SvelteKit 3. Looked up next to
 * this file rather than in the working directory, which is the repo root when
 * ESLint runs from there (an editor, a path given from the root) and then held
 * no config, so .svelte files were linted without the project's runes option.
 * A config that does not load fails the run instead of linting without it.
 */
const loadedSvelteConfig = await loadConfig(import.meta.dirname, { traverse: false });
if (!loadedSvelteConfig || !('config' in loadedSvelteConfig)) {
	throw new Error(
		`eslint.config.js: no Svelte config loaded from ${import.meta.dirname}` +
			(loadedSvelteConfig ? `: ${String(loadedSvelteConfig.error)}` : '')
	);
}
const svelteConfig = loadedSvelteConfig.config;

const gitignorePath = path.resolve(import.meta.dirname, '.gitignore');

export default defineConfig(
	includeIgnoreFile(gitignorePath),
	{
		// Rust/Tauri build artifacts must not be linted.
		ignores: [
			'src-tauri/target/**',
			'src-tauri/gen/**',
			'build/**',
			'.svelte-kit/**',
			'static/mockServiceWorker.js'
		]
	},
	js.configs.recommended,
	ts.configs.recommended,
	svelte.configs.recommended,
	{
		languageOptions: { globals: { ...globals.browser, ...globals.node } },
		rules: {
			// typescript-eslint strongly recommend that you do not use the no-undef lint rule on TypeScript projects.
			// see: https://typescript-eslint.io/troubleshooting/faqs/eslint/#i-get-errors-from-the-no-undef-rule-about-global-variables-not-being-defined-even-though-there-are-no-typescript-errors
			'no-undef': 'off',
			'@typescript-eslint/no-unused-vars': [
				'error',
				{ argsIgnorePattern: '^_', varsIgnorePattern: '^_' }
			]
		}
	},
	{
		// `projectService` is what `no-deprecated` reads types through. It was
		// off here while no rule for components needed types.
		files: ['**/*.svelte', '**/*.svelte.ts', '**/*.svelte.js'],
		languageOptions: {
			parserOptions: {
				projectService: true,
				extraFileExtensions: ['.svelte'],
				parser: ts.parser,
				svelteConfig
			}
		},
		rules: { '@typescript-eslint/no-deprecated': 'error' }
	},
	{
		// The build and gate scripts and the tool configs. They are in no
		// tsconfig the app is checked with, so they bring a program of their own.
		files: ['scripts/**/*.mjs', 'src-tauri/scripts/**/*.mjs', '*.config.{js,ts}'],
		languageOptions: {
			parserOptions: { project: './tsconfig.scripts.json', tsconfigRootDir: import.meta.dirname }
		},
		rules: { '@typescript-eslint/no-deprecated': 'error' }
	},
	{
		// Type-aware rules for app TS code. A dropped promise rejection in the
		// boot/sidecar path surfaces as a silent hang or an unhandled-rejection
		// boot error (see lib/backend/sidecar.ts, lib/api/session.ts) — make
		// "fire and forget" explicit with `void` or handle the rejection.
		files: ['src/**/*.ts'],
		ignores: ['**/*.svelte.ts'],
		languageOptions: {
			parserOptions: { projectService: true }
		},
		rules: {
			'@typescript-eslint/no-floating-promises': 'error',
			'@typescript-eslint/await-thenable': 'error',
			// A deprecated framework API is otherwise invisible here: it type-checks,
			// `svelte-check` stays silent, and the JSDoc `@deprecated` is only in
			// node_modules. That is how `$app/stores` survived twelve files after
			// SvelteKit 2.12 deprecated it. The blocks above turn it on for the
			// components, the scripts and the configs too. What it still cannot see
			// is an API whose types carry no `@deprecated` mark, such as `open` of
			// @tauri-apps/plugin-shell was: deprecated in the Rust half alone.
			'@typescript-eslint/no-deprecated': 'error'
		}
	},
	{
		// Class merging goes through `#lib/utils.js`, which teaches tailwind-merge
		// the font sizes app.css adds. A merger imported straight from the
		// library does not know them and drops `text-caption` before a colour.
		files: ['src/**/*.{ts,svelte}'],
		ignores: ['src/lib/utils.ts'],
		rules: {
			'no-restricted-imports': [
				'error',
				{
					paths: [
						{
							name: 'tailwind-merge',
							message: "Use cn from '#lib/utils.js', which knows app.css's font sizes."
						},
						{
							name: 'tailwind-variants',
							importNames: ['tv', 'createTV', 'cn', 'cnMerge', 'twMerge'],
							message: "Use tv or cn from '#lib/utils.js', which know app.css's font sizes."
						}
					],
					patterns: [
						{
							// /lite, /merge and /config each carry a tv or a merger of their own.
							group: ['tailwind-variants/*'],
							message: "Use tv or cn from '#lib/utils.js', which know app.css's font sizes."
						}
					]
				}
			]
		}
	},
	{
		rules: {
			'svelte/button-has-type': 'error',
			// Allow dynamic goto() with query strings and folder names taken from
			// state (`folderHref` already returns a `resolve()`-ed URL, but the
			// rule cannot tell).
			'svelte/no-navigation-without-resolve': 'off'
		}
	}
);
