import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/*
 * The installer template is compiled by the Tauri bundler, which ships only as
 * a binary, and run on a Windows runner by the two smokes in
 * release-candidate-smoke.yml. What those cannot show before a candidate
 * exists is held here on the template's text: that its own name for the
 * sidecar is the one the bundle installs, and that the sidecar is ended and
 * its folders emptied before the first file is written or deleted. The update
 * smoke (installed-app-update-smoke.mjs) is what proves the effect, once the
 * installed version and the candidate differ.
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (relative) => readFileSync(path.join(here, relative), 'utf8');
const template = read('../src-tauri/windows/nsis-installer.nsi').replaceAll('\r\n', '\n');
const config = JSON.parse(read('../src-tauri/tauri.conf.json'));

function section(name) {
	const start = template.indexOf(`\nSection ${name}\n`);
	expect(start, `Section ${name} is in the template`).toBeGreaterThan(-1);
	return template.slice(start, template.indexOf('\nSectionEnd', start));
}

function expectBefore(body, steps, marker) {
	const end = body.indexOf(marker);
	expect(end, `${marker} is in the section`).toBeGreaterThan(-1);
	for (const step of steps) {
		const at = body.indexOf(step);
		expect(at, `${step} is in the section`).toBeGreaterThan(-1);
		expect(at, `${step} comes before ${marker}`).toBeLessThan(end);
	}
}

describe('nsis-installer.nsi and the sidecar', () => {
	it('names the sidecar launcher after externalBin', () => {
		const [externalBin] = config.bundle.externalBin;

		expect(template).toContain(`!define SIDECARBINARYNAME "${path.posix.basename(externalBin)}"`);
	});

	it('empties exactly the folders the bundle installs the sidecar image into', () => {
		const folders = [...template.matchAll(/RMDir \/r "\$INSTDIR\\([^"]+)"/g)].map((m) => m[1]);

		expect(folders.sort()).toEqual(['app', 'runtime']);
		expect(Object.values(config.bundle.resources)).toEqual(expect.arrayContaining(folders));
	});

	it('ends the sidecar and empties its folders before installing a file', () => {
		expectBefore(
			section('Install'),
			[
				'!insertmacro CheckIfSidecarIsRunning',
				'${If} ${FileExists} "$INSTDIR\\${SIDECARBINARYNAME}.exe"',
				'RMDir /r "$INSTDIR\\app"',
				'RMDir /r "$INSTDIR\\runtime"'
			],
			'File "${MAINBINARYSRCPATH}"'
		);
	});

	it('ends the sidecar before uninstalling a file', () => {
		expectBefore(
			section('Uninstall'),
			['!insertmacro CheckIfSidecarIsRunning'],
			'Delete "$INSTDIR\\${MAINBINARYNAME}.exe"'
		);
	});
});

describe('nsis-installer.nsi and the install folder', () => {
	/*
	 * The program goes two levels down, Programs\VoxRox\Mail, so uninstalling it
	 * must not leave an empty VoxRox behind. The parent is removed by its name,
	 * which has to be the middle segment of INSTALLDIRSUBPATH, and without /r:
	 * /D= can put the program anywhere, and a folder that still holds anything
	 * is not ours to empty.
	 */
	it('removes the install folder, then its VoxRox parent once that is empty', () => {
		const [, subpath] = template.match(/!define INSTALLDIRSUBPATH "([^"]+)"/) ?? [];
		const [, parentName] = subpath.split('\\');
		const body = section('Uninstall');
		const own = body.indexOf('RMDir "$INSTDIR"\n');
		const guard = body.indexOf(`\${If} $R1 == "${parentName}"`);
		const parent = body.indexOf('RMDir "$R0"');

		expect(parentName).toBe('VoxRox');
		expect(own, 'the install folder is removed').toBeGreaterThan(-1);
		expect(guard, 'the parent is checked by its name').toBeGreaterThan(own);
		expect(parent, 'the parent is removed after the check').toBeGreaterThan(guard);
		expect(body).not.toMatch(/RMDir \/r "\$R0"/);
	});
});

describe('nsis-installer.nsi and a screen reader', () => {
	/*
	 * MUI reads these defines when its first page and its language are inserted,
	 * so a define after them is silently ignored and Cancel quits unasked again.
	 */
	it('asks before Cancel ends the installer or the uninstaller, with No as the default', () => {
		const firstPage = template.search(/!insertmacro MUI_(UN)?PAGE_/);

		for (const define of [
			'MUI_ABORTWARNING',
			'MUI_ABORTWARNING_CANCEL_DEFAULT',
			'MUI_UNABORTWARNING',
			'MUI_UNABORTWARNING_CANCEL_DEFAULT'
		]) {
			const at = template.indexOf(`!define ${define}\n`);
			expect(at, `${define} is defined`).toBeGreaterThan(-1);
			expect(at, `${define} comes before the first page`).toBeLessThan(firstPage);
		}
	});

	/*
	 * NVDA reads a page's labels and single-line fields before its focused
	 * control. On the uninstaller's confirm page that was the folder, before the
	 * checkbox focus starts on (#1163).
	 */
	it('takes the confirm page folder out of what is read before the checkbox', () => {
		const start = template.indexOf('Function un.ConfirmPageShow\n');
		const body = template.slice(start, template.indexOf('\nFunctionEnd', start));

		expect(body).toContain('${NSD_GetText} $mui.UnConfirmPage.DirectoryText');
		expect(body).toContain('${NSD_GetText} $mui.UnConfirmPage.Directory ');
		expect(body).toContain("'user32::DestroyWindow(p $mui.UnConfirmPage.DirectoryText)'");
		expect(body).toContain('ShowWindow $mui.UnConfirmPage.Directory ${SW_HIDE}');
	});
});
