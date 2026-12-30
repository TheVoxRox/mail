// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import {
	isMailHtml,
	mailHtmlToDraftText,
	mailHtmlToPlainText,
	sanitizeMailHtml
} from './content-sanitizer.js';

interface HtmlToTextVector {
	why: string;
	message: string;
	stored: string;
	text: string;
}

interface DraftTextVector {
	why: string;
	text: string;
	stored: string;
}

function readVectors<T>(path: string): T[] {
	// Not new URL(…, import.meta.url), which Vite rewrites to an http address here.
	return JSON.parse(readFileSync(resolve(import.meta.dirname, '../../../..', path), 'utf8'))
		.vectors as T[];
}

// The vectors the backend's HtmlPlainTextTest runs too: the plain-text view has
// the lines a reply would quote.
const vectors = readVectors<HtmlToTextVector>(
	'backend/src/test/resources/text/html-to-text-vectors.json'
);
const draftVectors = readVectors<DraftTextVector>(
	'backend/src/test/resources/text/draft-text-vectors.json'
);

describe('the plain text vectors shared with the backend', () => {
	it.each(vectors)('$why', (vector) => {
		expect(mailHtmlToPlainText(vector.stored)).toBe(vector.text);
		expect(mailHtmlToPlainText(vector.message)).toBe(vector.text);
	});
});

describe('mailHtmlToDraftText', () => {
	it.each(draftVectors)('$why', (vector) => {
		expect(mailHtmlToDraftText(vector.stored)).toBe(vector.text);
	});

	it('leaves out the line ends the text closes with', () => {
		expect(mailHtmlToDraftText(draftVectors[0].stored.replace('</pre>', '\r\n\r\n</pre>'))).toBe(
			draftVectors[0].text
		);
	});

	it.each([
		['of HTML', '<div>Hello,</div>\n<div><br></div>\n<div>Jan</div>', 'Hello,\n\nJan'],
		['of more than the one text', '<pre>One</pre>\n<div>Two</div>', 'One\nTwo'],
		['with markup in its preformatted text', '<pre>One<br>  Two</pre>', 'One\n  Two']
	])('flattens a draft %s', (_which, body, text) => {
		expect(
			mailHtmlToDraftText(`<div class='mail-content-wrapper' style='all: revert;'>${body}</div>`)
		).toBe(text);
	});
});

describe('mailHtmlToPlainText', () => {
	it('flattens a long run of blanks in linear time', () => {
		const blanks = ' '.repeat(300_000);

		expect(mailHtmlToPlainText(`a${blanks}b`)).toBe('a b');
		expect(mailHtmlToPlainText(`<pre>a${blanks}b</pre>`)).toHaveLength(300_002);
	}, 5_000);

	it('flattens tens of thousands of lines in linear time', () => {
		const lines = 50_000;

		expect(mailHtmlToPlainText('<div>line</div>'.repeat(lines))).toHaveLength(5 * lines - 1);
	}, 5_000);

	it('unwraps the backend mail-content-wrapper to plain text', () => {
		const html =
			"<div class='mail-content-wrapper' style='all: revert;'>this is an email sending test.</div>";
		expect(mailHtmlToPlainText(html)).toBe('this is an email sending test.');
	});

	it('turns <br> into newlines', () => {
		expect(mailHtmlToPlainText('first<br>second')).toBe('first\nsecond');
	});

	it('separates paragraphs with a blank line', () => {
		expect(mailHtmlToPlainText('<p>one</p><p>two</p>')).toBe('one\n\ntwo');
	});

	it('decodes HTML entities', () => {
		expect(mailHtmlToPlainText('<div>a &lt; b &amp; c</div>')).toBe('a < b & c');
	});

	it('returns empty string for empty input', () => {
		expect(mailHtmlToPlainText('')).toBe('');
	});

	it('drops script and style bodies instead of leaking their source', () => {
		const html = '<div>before<script>window.__x=1</script><style>.a{color:red}</style>after</div>';
		const text = mailHtmlToPlainText(html);
		expect(text).not.toContain('window.__x');
		expect(text).not.toContain('color:red');
		expect(text).toContain('before');
		expect(text).toContain('after');
	});
});

describe('isMailHtml', () => {
	it('detects HTML content', () => {
		expect(isMailHtml('<p>hello</p>')).toBe(true);
		expect(isMailHtml('plain text')).toBe(false);
		expect(isMailHtml('<custom-element>x</custom-element>')).toBe(true);
	});

	it('does not treat angle brackets in text as HTML', () => {
		expect(isMailHtml('1 < 2')).toBe(false);
		expect(isMailHtml('< not a tag')).toBe(false);
	});
});

describe('sanitizeMailHtml — XSS hardening', () => {
	it('removes <script> tags entirely', () => {
		const result = sanitizeMailHtml('<p>hi</p><script>alert(1)</script>');
		expect(result).toBe('<p>hi</p>');
		expect(result).not.toContain('alert');
	});

	it('removes <style> tags entirely', () => {
		const result = sanitizeMailHtml('<style>body{display:none}</style><p>hi</p>');
		expect(result).toBe('<p>hi</p>');
		expect(result).not.toContain('display:none');
	});

	it('removes <iframe>, <object>, <embed>', () => {
		const result = sanitizeMailHtml(
			'<iframe src="https://evil.test"></iframe><object data="x"></object><embed src="y"><p>safe</p>'
		);
		expect(result).toBe('<p>safe</p>');
	});

	it('removes form-related elements', () => {
		const result = sanitizeMailHtml(
			'<form><input name="pw"><button>Go</button><textarea></textarea></form><p>safe</p>'
		);
		expect(result).toBe('<p>safe</p>');
	});

	it('removes <link> and <meta>', () => {
		const result = sanitizeMailHtml(
			'<link rel="stylesheet" href="evil.css"><meta http-equiv="refresh" content="0;url=evil"><p>safe</p>'
		);
		expect(result).toBe('<p>safe</p>');
	});

	it('strips on* event handlers from allowed elements', () => {
		const result = sanitizeMailHtml('<p onclick="alert(1)" onmouseover="alert(2)">hi</p>');
		expect(result).toBe('<p>hi</p>');
		expect(result).not.toContain('onclick');
		expect(result).not.toContain('alert');
	});

	it('strips style attribute (CSS-based XSS / data exfiltration via background-image)', () => {
		const result = sanitizeMailHtml('<p style="background:url(javascript:alert(1))">hi</p>');
		expect(result).toBe('<p>hi</p>');
		expect(result).not.toContain('style');
	});

	it('blocks javascript: in <a href>', () => {
		const result = sanitizeMailHtml('<a href="javascript:alert(1)">click</a>');
		expect(result).toBe('<a>click</a>');
		expect(result).not.toContain('javascript');
	});

	it('blocks data: in <a href>', () => {
		const result = sanitizeMailHtml('<a href="data:text/html,<script>alert(1)</script>">click</a>');
		expect(result).toBe('<a>click</a>');
	});

	it('keeps http/https/mailto/tel hrefs and adds rel/target safety', () => {
		const result = sanitizeMailHtml(
			'<a href="https://example.test">a</a><a href="http://example.test">b</a><a href="mailto:x@y.test">c</a><a href="tel:+1">d</a>'
		);
		expect(result).toContain('href="https://example.test"');
		expect(result).toContain('href="http://example.test"');
		expect(result).toContain('href="mailto:x@y.test"');
		expect(result).toContain('href="tel:+1"');
		// Every kept <a> gets target="_blank" + rel="noopener noreferrer nofollow"
		const targetCount = (result.match(/target="_blank"/g) ?? []).length;
		const relCount = (result.match(/rel="noopener noreferrer nofollow"/g) ?? []).length;
		expect(targetCount).toBe(4);
		expect(relCount).toBe(4);
	});

	it('drops javascript: in <img src>', () => {
		const result = sanitizeMailHtml('<img src="javascript:alert(1)" alt="x">');
		expect(result).not.toContain('javascript');
		expect(result).not.toContain('<img');
	});

	it('drops <img> when src is removed (empty img)', () => {
		const result = sanitizeMailHtml('<img src="http://tracker.test/1.gif">');
		// http: is not an inline image data URL and is not allowed for <img src>
		expect(result).not.toContain('<img');
	});

	it('leaves the text of a dropped <img>, so a link made of it has a name', () => {
		const out = sanitizeMailHtml(
			'<a href="https://example.com/"><img src="http://example.com/a.png" alt=" My &lt;order&gt; "></a>'
		);
		expect(out).toContain('>My &lt;order&gt;</a>');
		expect(out).not.toContain('<img');
	});

	it('keeps inline data:image/* base64 src on <img>', () => {
		const tinyPng =
			'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
		const result = sanitizeMailHtml(`<img src="${tinyPng}" alt="dot">`);
		expect(result).toContain(`src="${tinyPng}"`);
		expect(result).toContain('alt="dot"');
	});

	it('keeps allowed inline image formats only (no SVG)', () => {
		const svgDataUrl = 'data:image/svg+xml;base64,PHN2ZyBvbmxvYWQ9ImFsZXJ0KDEpIj48L3N2Zz4=';
		const result = sanitizeMailHtml(`<img src="${svgDataUrl}">`);
		// SVG data URLs can carry onload handlers → must be rejected
		expect(result).not.toContain('svg+xml');
	});

	it('preserves a remote https image inertly (data-voxrox-remote-src, no live src)', () => {
		const result = sanitizeMailHtml(
			'<img data-voxrox-remote-src="https://cdn.test/logo.png" alt="logo">'
		);
		expect(result).toContain('data-voxrox-remote-src="https://cdn.test/logo.png"');
		expect(result).toContain('alt="logo"');
		// A live src is space-separated from the tag; the data-*-remote-src attr is not.
		expect(result).not.toContain(' src="https://cdn.test/logo.png"');
	});

	it('drops a non-https remote reference (http / javascript are never opted into)', () => {
		expect(
			sanitizeMailHtml('<img data-voxrox-remote-src="http://cdn.test/logo.png">')
		).not.toContain('<img');
		expect(sanitizeMailHtml('<img data-voxrox-remote-src="javascript:alert(1)">')).not.toContain(
			'<img'
		);
	});

	it('strips srcset, srcdoc, formaction and other unknown attributes', () => {
		const result = sanitizeMailHtml(
			'<a srcset="x" srcdoc="<script>alert(1)</script>" formaction="javascript:alert(1)">click</a>'
		);
		expect(result).toBe('<a>click</a>');
	});

	it('unwraps unknown tags (does not delete their children)', () => {
		const result = sanitizeMailHtml('<custom-element>text inside</custom-element>');
		expect(result).toBe('text inside');
	});

	it('unwraps <svg> (with hostile onload) while preserving text', () => {
		const result = sanitizeMailHtml('<svg onload="alert(1)">caption</svg>');
		// <svg> is not in the allow-list → unwrapped to its text content,
		// and onload is dropped as part of unwrap (no attributes survive).
		expect(result).not.toContain('alert');
		expect(result).not.toContain('onload');
		expect(result).toContain('caption');
	});

	it('preserves allowed block + inline elements', () => {
		const result = sanitizeMailHtml(
			'<p>plain</p><strong>bold</strong><em>em</em><blockquote>q</blockquote><h1>h</h1><table><tr><td>cell</td></tr></table>'
		);
		expect(result).toContain('<p>plain</p>');
		expect(result).toContain('<strong>bold</strong>');
		expect(result).toContain('<em>em</em>');
		expect(result).toContain('<blockquote>q</blockquote>');
		expect(result).toContain('<h1>h</h1>');
		expect(result).toContain('<td>cell</td>');
	});

	it('keeps a linkified URL inside a plain-text body openable', () => {
		// Exactly what the backend emits for a text/plain body whose text contained
		// a bare URL (HtmlSanitizer.escapePlainText, audit F4): the anchor must
		// survive the frontend allow-list and get the target/rel the frame bridge
		// relies on, with <pre> preserving the layout around it.
		const result = sanitizeMailHtml(
			"<div class='mail-content-wrapper' style='all: revert;'><pre>See <a href=\"https://example.test/a?x=1&amp;y=2\">https://example.test/a?x=1&amp;y=2</a> please</pre></div>"
		);
		expect(result).toContain('<pre>');
		expect(result).toContain('href="https://example.test/a?x=1&amp;y=2"');
		expect(result).toContain('target="_blank"');
		expect(result).toContain('rel="noopener noreferrer nofollow"');
	});

	it('sanitises colspan/rowspan to digits only', () => {
		const result = sanitizeMailHtml(
			'<table><tr><td colspan="2; evil" rowspan="1">x</td></tr></table>'
		);
		expect(result).toContain('colspan="2"');
		expect(result).toContain('rowspan="1"');
		expect(result).not.toContain('evil');
	});

	it('returns empty string when DOMParser is unavailable', () => {
		const original = globalThis.DOMParser;
		// @ts-expect-error — simulating server-side / non-DOM environment
		delete globalThis.DOMParser;
		try {
			expect(sanitizeMailHtml('<p>hi</p>')).toBe('');
		} finally {
			globalThis.DOMParser = original;
		}
	});

	it('uses the provided origin to resolve relative hrefs', () => {
		const result = sanitizeMailHtml('<a href="/page">a</a>', 'https://app.example.test');
		// Relative URLs resolve to a safe protocol → href is kept verbatim.
		expect(result).toContain('href="/page"');
	});

	it('handles deeply nested malicious payload', () => {
		const evil =
			'<div><span><p><img src="javascript:alert(1)"><script>alert(2)</script></p><a href="javascript:alert(3)" onclick="alert(4)">x</a></span></div>';
		const result = sanitizeMailHtml(evil);
		expect(result).not.toMatch(/javascript|alert|onclick|script/i);
	});
});
