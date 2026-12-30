const allowedHtmlTags = new Set([
	'a',
	'abbr',
	'b',
	'blockquote',
	'br',
	'caption',
	'code',
	'col',
	'colgroup',
	'dd',
	'del',
	'div',
	'dl',
	'dt',
	'em',
	'h1',
	'h2',
	'h3',
	'h4',
	'h5',
	'h6',
	'hr',
	'i',
	'img',
	'li',
	'ol',
	'p',
	'pre',
	'q',
	's',
	'small',
	'span',
	'strong',
	'sub',
	'sup',
	'table',
	'tbody',
	'td',
	'tfoot',
	'th',
	'thead',
	'tr',
	'u',
	'ul'
]);

const allowedUriProtocols = new Set(['http:', 'https:', 'mailto:', 'tel:']);

/**
 * Inert attribute carrying a remote https image URL that the backend sanitizer
 * preserved without ever making it a live `src` (see HtmlSanitizer). It stays
 * inert here too — the mail frame only promotes it to a real `src` under the
 * user's explicit "load remote images" gesture (content-rendering audit F2).
 */
export const REMOTE_IMAGE_ATTR = 'data-voxrox-remote-src';

function isSafeLink(value: string, origin: string): boolean {
	try {
		const url = new URL(value, origin);
		return allowedUriProtocols.has(url.protocol);
	} catch {
		return false;
	}
}

function isInlineImage(value: string): boolean {
	return /^data:image\/(?:gif|png|jpe?g|webp|bmp);base64,[a-z0-9+/=\s]+$/i.test(value);
}

/** True only for an absolute `https:` URL — the one remote scheme we ever opt into. */
function isRemoteHttpsImage(value: string): boolean {
	try {
		return new URL(value).protocol === 'https:';
	} catch {
		return false;
	}
}

function unwrapElement(element: Element): void {
	const parent = element.parentNode;
	if (!parent) return;
	while (element.firstChild) {
		parent.insertBefore(element.firstChild, element);
	}
	parent.removeChild(element);
}

function sanitizeElement(element: Element, origin: string): void {
	const tagName = element.tagName.toLowerCase();

	if (!allowedHtmlTags.has(tagName)) {
		unwrapElement(element);
		return;
	}

	for (const attr of Array.from(element.attributes)) {
		const name = attr.name.toLowerCase();
		const value = attr.value.trim();

		element.removeAttribute(attr.name);

		if (tagName === 'a' && name === 'href' && isSafeLink(value, origin)) {
			element.setAttribute('href', value);
			element.setAttribute('target', '_blank');
			element.setAttribute('rel', 'noopener noreferrer nofollow');
			continue;
		}

		if (tagName === 'img' && name === 'src' && isInlineImage(value)) {
			element.setAttribute('src', value);
			continue;
		}

		if (tagName === 'img' && name === REMOTE_IMAGE_ATTR && isRemoteHttpsImage(value)) {
			// Kept inert (no live src). The frame promotes it to a real src only
			// when the user opts into loading remote images for this message.
			element.setAttribute(REMOTE_IMAGE_ATTR, value);
			continue;
		}

		if (tagName === 'img' && name === 'alt') {
			element.setAttribute('alt', value);
			continue;
		}

		if ((tagName === 'td' || tagName === 'th') && (name === 'colspan' || name === 'rowspan')) {
			element.setAttribute(name, value.replace(/[^0-9]/g, ''));
		}
	}

	// An <img> that ended up with neither a usable inline src nor a preserved
	// remote reference (e.g. a dropped remote/cid src) would render broken: its
	// text stands in its place, as the backend leaves it.
	if (
		tagName === 'img' &&
		!element.hasAttribute('src') &&
		!element.hasAttribute(REMOTE_IMAGE_ATTR)
	) {
		element.replaceWith(document.createTextNode(element.getAttribute('alt') ?? ''));
	}
}

export function isMailHtml(content: string): boolean {
	return /<\w+[\s\S]*?>/.test(content);
}

/** The elements that start a line and end one, of those the backend's sanitizer keeps. */
const BLOCK_TAGS = new Set(
	'blockquote caption dd div dl dt h1 h2 h3 h4 h5 h6 li ol pre table tr ul'.split(' ')
);

/**
 * Flattens display HTML (as returned by the content endpoint, wrapped in the
 * backend's `mail-content-wrapper`) into plain text, for the plain-text view and
 * for a draft of HTML opened in the compose editor. The lines are the ones a browser
 * shows: a block starts a line and ends one, <br> ends one, a paragraph has an
 * empty line around it, the cells of a row stand apart by a blank, and white
 * space of the source is one blank, except in <pre>. The backend lays its HTML
 * out with line breaks of its own, so counting those as lines set the lines of
 * the message apart by empty ones (content rendering audit F11).
 *
 * The rules are those of the backend's `HtmlPlainText`, which quotes a message
 * in a reply; the vectors in
 * `backend/src/test/resources/text/html-to-text-vectors.json` run on both.
 */
export function mailHtmlToPlainText(html: string): string {
	if (!html) return '';
	if (typeof DOMParser === 'undefined') return html;

	const doc = new DOMParser().parseFromString(html, 'text/html');
	// Drop non-visible elements first — their source (e.g. a <script> body) would
	// otherwise leak into the flattened plain text.
	doc.querySelectorAll('script, style').forEach((node) => node.remove());

	const chunks: string[] = [];
	// How many line breaks the text ends with; its beginning is a line start too.
	let breaks = 2;
	// White space was read and not written yet: it counts only inside a line.
	let blank = false;
	const append = (source: string) => {
		if (source === '') return;
		if (blank && breaks === 0) chunks.push(' ');
		blank = false;
		chunks.push(source);
		let end = source.length;
		while (end > 0 && source[end - 1] === '\n') end--;
		breaks = source.length - end + (end === 0 ? breaks : 0);
	};
	const newLine = () => {
		blank = false;
		append('\n');
	};
	const startLine = () => {
		blank = false;
		if (breaks === 0) newLine();
	};
	const emptyLine = () => {
		startLine();
		if (breaks === 1) newLine();
	};
	const walk = (parent: Node, preformatted: boolean) => {
		for (const node of parent.childNodes) {
			if (node.nodeType === Node.TEXT_NODE) {
				const source = node.nodeValue ?? '';
				if (preformatted) {
					append(source);
					continue;
				}
				// Not \s: a no-break space is a character of the text.
				source.split(/[ \t\n\r\f]+/).forEach((word, index) => {
					if (index > 0) blank = true;
					append(word);
				});
				continue;
			}
			if (!(node instanceof Element)) continue;
			const tag = node.tagName.toLowerCase();
			if (tag === 'br') {
				newLine();
				continue;
			}
			const breakLine = tag === 'p' ? emptyLine : BLOCK_TAGS.has(tag) ? startLine : undefined;
			if (tag === 'td' || tag === 'th') blank = true;
			breakLine?.();
			walk(node, preformatted || tag === 'pre');
			breakLine?.();
		}
	};
	walk(doc.body, false);

	return (
		chunks
			.join('')
			// Tried only where a run of blanks begins, so a long run takes linear time.
			.replace(/(?<![ \t])[ \t]*\r?\n/g, '\n')
			.replace(/\n{3,}/g, '\n\n')
			.trim()
	);
}

/**
 * The text of a draft as it was typed. A draft of plain text, as the app saves
 * it, comes in one <pre> that holds the text as it is; flattened as any other
 * message it lost the second empty line of a gap, the empty lines it began with
 * and the blank of the signature separator, and the next save wrote that to the
 * server. A draft of HTML, written in another program, is flattened. The line
 * ends the text closes with are left out: a server may add one of its own, and
 * each save would add another.
 *
 * The vectors in `backend/src/test/resources/text/draft-text-vectors.json` are
 * what the backend's `HtmlSanitizer.escapePlainText` makes of a typed text.
 */
export function mailHtmlToDraftText(html: string): string {
	if (typeof DOMParser === 'undefined') return mailHtmlToPlainText(html);

	const wrapper = new DOMParser().parseFromString(html, 'text/html').body;
	const pre = onlyChild(onlyChild(wrapper, 'mail-content-wrapper'));
	// The one markup the backend puts into plain text is a link around an address.
	if (pre?.tagName !== 'PRE' || pre.querySelector(':not(a)')) return mailHtmlToPlainText(html);

	const text = pre.textContent ?? '';
	let end = text.length;
	while (end > 0 && text[end - 1] === '\n') end--;
	return text.slice(0, end);
}

/** The element that is all there is in `parent`, of the class when one is given. */
function onlyChild(parent: Element | null, className?: string): Element | null {
	const child = parent?.childNodes.length === 1 ? parent.firstElementChild : null;
	return child && (!className || child.classList.contains(className)) ? child : null;
}

export function sanitizeMailHtml(html: string, origin?: string): string {
	if (typeof DOMParser === 'undefined') return '';

	const baseOrigin =
		origin ?? (typeof window === 'undefined' ? 'http://localhost' : window.location.origin);
	const doc = new DOMParser().parseFromString(html, 'text/html');

	doc
		.querySelectorAll(
			'script, style, link, meta, iframe, object, embed, form, input, button, textarea'
		)
		.forEach((node) => node.remove());

	Array.from(doc.body.querySelectorAll('*')).forEach((element) =>
		sanitizeElement(element, baseOrigin)
	);

	return doc.body.innerHTML;
}
