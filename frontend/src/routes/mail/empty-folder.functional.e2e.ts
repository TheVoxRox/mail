import { expect, test } from '@playwright/test';
import { openApp, setPrefs } from '../e2e-helpers';

/**
 * Emptying the trash and the junk folder (#1078): a button at the right end of
 * the list's toolbar, in those two folders only, which asks the server for the
 * count, confirms it, and deletes the whole folder for good.
 */
const fixture = {
	accountId: 1,
	trashIds: ['trash-01', 'trash-02'],
	junkId: 'junk-plan-01',
	inboxId: 'msg-03'
};

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

function emptyRequestsOf(page: import('@playwright/test').Page): string[] {
	const requests: string[] = [];
	page.on('request', (request) => {
		if (request.method() === 'POST' && /\/folders\/empty$/.test(request.url())) {
			requests.push(request.postData() ?? '');
		}
	});
	return requests;
}

test.describe('Vyprázdnění koše a spamu', () => {
	test('tlačítko je v koši a ve spamu i bez výběru, v doručené poště není', async ({ page }) => {
		const bar = page.getByRole('toolbar', { name: 'Hromadné akce' });

		await openApp(page, `/mail/${fixture.accountId}/TRASH`);
		await expect(
			page.locator(`[role="row"][data-stable-id="${fixture.trashIds[0]}"]`)
		).toBeVisible();
		await expect(bar.getByRole('button', { name: 'Vyprázdnit koš' })).toBeVisible();

		await openApp(page, `/mail/${fixture.accountId}/JUNK`);
		await expect(page.locator(`[role="row"][data-stable-id="${fixture.junkId}"]`)).toBeVisible();
		await expect(bar.getByRole('button', { name: 'Vyprázdnit spam' })).toBeVisible();

		await openApp(page, `/mail/${fixture.accountId}/INBOX`);
		await expect(page.locator(`[role="row"][data-stable-id="${fixture.inboxId}"]`)).toBeVisible();
		await expect(bar.getByRole('button', { name: /Vyprázdnit/ })).toHaveCount(0);
	});

	test('vyprázdnění koše se potvrzuje s počtem; zrušení nic nesmaže, potvrzení koš vyprázdní a fokus přejde na prázdný seznam', async ({
		page
	}) => {
		const emptyRequests = emptyRequestsOf(page);
		await openApp(page, `/mail/${fixture.accountId}/TRASH`);
		await expect(
			page.locator(`[role="row"][data-stable-id="${fixture.trashIds[0]}"]`)
		).toBeVisible();

		const emptyButton = page
			.getByRole('toolbar', { name: 'Hromadné akce' })
			.getByRole('button', { name: 'Vyprázdnit koš' });
		await emptyButton.click();

		const dialog = page.getByRole('dialog', { name: 'Vyprázdnit koš' });
		await expect(dialog).toBeVisible();
		await expect(dialog).toContainText('Trvale smazat 2 zprávy z koše? Tuto akci nelze vzít zpět.');
		await dialog.getByRole('button', { name: 'Zrušit' }).click();
		await expect(dialog).not.toBeVisible();

		expect(emptyRequests).toEqual([]);
		await expect(
			page.locator(`[role="row"][data-stable-id="${fixture.trashIds[1]}"]`)
		).toBeVisible();

		await emptyButton.click();
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Smazat trvale' }).click();

		await expect(
			page.getByRole('region', { name: 'Oznámení' }).getByText('Trvale smazány 2 zprávy.')
		).toBeVisible();
		for (const stableId of fixture.trashIds) {
			await expect(page.locator(`[role="row"][data-stable-id="${stableId}"]`)).toHaveCount(0);
		}
		await expect(page.getByText('Tato složka je prázdná.')).toBeFocused();
		expect(emptyRequests).toHaveLength(1);
		expect(JSON.parse(emptyRequests[0])).toMatchObject({ folderRef: 'TRASH' });
	});

	/*
	 * The server had refused to move a message out of the trash, which nothing says
	 * at that moment. The grouped list reads the local copy alone, so right after the
	 * emptying it is empty: only the answer tells the user of the message.
	 */
	test('zprávu, kterou server odmítl přesunout, hlášení po vyprázdnění uvede a zůstane, dokud se nezavře', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right', messageGrouping: 'grouped' });
		await page.addInitScript(() => {
			const original = window.fetch.bind(window);
			window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
				const response = await original(input, init);
				const url = input instanceof Request ? input.url : String(input);
				if (!/\/folders\/empty$/.test(url)) return response;
				return Response.json({ removed: 1, unreadCount: 1, refusedLeft: 1 });
			};
		});
		await openApp(page, `/mail/${fixture.accountId}/TRASH`);
		await page
			.getByRole('toolbar', { name: 'Hromadné akce' })
			.getByRole('button', { name: 'Vyprázdnit koš' })
			.click();
		await page
			.getByRole('dialog', { name: 'Vyprázdnit koš' })
			.getByRole('button', { name: 'Smazat trvale' })
			.click();

		const notice = page
			.getByRole('region', { name: 'Oznámení' })
			.getByText(
				'Trvale smazána 1 zpráva. 1 zpráva zůstala ve složce Koš, protože ji server odmítl přesunout nebo smazat. Až bude zpátky v seznamu, příští vyprázdnění ji smaže.'
			);
		await expect(notice).toBeVisible();
		await expect(page.getByText('Tato složka je prázdná.')).toBeFocused();
		// Every other toast is gone after five seconds.
		await page.waitForTimeout(5500);
		await expect(notice).toBeVisible();
	});

	test('vyprázdnění spamu řekne, že se do koše nic nepřesune', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/JUNK`);
		await expect(page.locator(`[role="row"][data-stable-id="${fixture.junkId}"]`)).toBeVisible();

		await page
			.getByRole('toolbar', { name: 'Hromadné akce' })
			.getByRole('button', { name: 'Vyprázdnit spam' })
			.click();

		const dialog = page.getByRole('dialog', { name: 'Vyprázdnit spam' });
		await expect(dialog).toContainText('Do koše se nic nepřesune.');
		await dialog.getByRole('button', { name: 'Smazat trvale' }).click();

		await expect(page.locator(`[role="row"][data-stable-id="${fixture.junkId}"]`)).toHaveCount(0);
	});
});
