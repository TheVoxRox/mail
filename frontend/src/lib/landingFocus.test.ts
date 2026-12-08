import { describe, expect, it } from 'vitest';
import { claimLandingFocus, takeLandingClaim } from './landingFocus.js';

describe('landing focus claim', () => {
	it('is unclaimed until a page claims it', () => {
		takeLandingClaim();
		expect(takeLandingClaim()).toBe(false);
	});

	it('answers a claim once, so the next navigation lands as usual', () => {
		takeLandingClaim();
		claimLandingFocus();
		expect(takeLandingClaim()).toBe(true);
		expect(takeLandingClaim()).toBe(false);
	});
});
