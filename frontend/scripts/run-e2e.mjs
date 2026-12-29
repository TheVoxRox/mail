import path from 'node:path';
import process from 'node:process';
import { runOrThrow } from './lib/run.mjs';

const rootDir = process.cwd();
const nodeExe = process.execPath;
const runner = path.join(rootDir, 'scripts', 'run-playwright-with-preview.mjs');

// One run for both suites: each run of the runner builds the app and starts a
// preview, and the two suites test the same build.
async function main() {
	await runOrThrow(nodeExe, [runner, '--project=functional', '--project=a11y'], { label: 'e2e' });
}

main().catch((error) => {
	console.error(error.message);
	process.exitCode = 1;
});
