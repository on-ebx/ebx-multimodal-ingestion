/*
 * ON EBX Multimodal Data Ingestion: the script of the module's pages (Home, Upload, Read a document, Review).
 * Copyright 2026 ON EBX. Licensed under the Apache License, Version 2.0 (see LICENSE).
 *
 * Loaded through UIDependencyRegisterer.addJavaScriptDependency. No page writes inline script: each page carries its
 * settings in data attributes of <div id="didx_page"> (data-page, data-url, data-poll, data-refresh), and buttons name
 * their action in data attributes (data-didx-op, data-didx-*), handled by one delegated listener below.
 * Values that come from the server are inserted with textContent; only fixed markup is built here.
 */
(function () {
	'use strict';

	/** Calls a user service's ajax URL with POST (parameters in the body), GET only where POST is refused; returns EBX's CDATA text. */
	async function ajax(url, params) {
		var body = new URLSearchParams();
		Object.keys(params || {}).forEach(function (k) { body.append(k, params[k]); });
		var r = await fetch(url, {
			method: 'POST', credentials: 'same-origin',
			headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: body.toString()
		});
		if (r.status === 405) {
			r = await fetch(url + (url.indexOf('?') < 0 ? '?' : '&') + body.toString(), { credentials: 'same-origin' });
		}
		var text = await r.text();
		var m = text.match(/<!\[CDATA\[([\s\S]*)\]\]>/);
		return m ? m[1] : text;
	}

	async function call(url, params) {
		var answer = JSON.parse(await ajax(url, params));
		if (answer && answer.error) {
			window.alert(answer.error);
			return null;
		}
		return answer;
	}

	function byId(id) { return document.getElementById(id); }

	function click(id) {
		var b = byId(id);
		if (b) { b.click(); }
	}

	function el(tag, cls, text) {
		var e = document.createElement(tag);
		if (cls) { e.className = cls; }
		if (text !== undefined && text !== null) { e.textContent = text; }
		return e;
	}

	/** The data-didx-* attributes of a button, without the prefix, as call parameters. */
	function params(button) {
		var p = {};
		Object.keys(button.dataset).forEach(function (k) {
			if (k.indexOf('didx') === 0 && k !== 'didxOp' && k !== 'didxConfirm') {
				var name = k.substring(4);
				p[name.charAt(0).toLowerCase() + name.substring(1)] = button.dataset[k];
			}
		});
		return p;
	}

	var page = null;

	// ------------------------------------------------------------------ actions shared by the pages

	async function open(id) {
		if (await call(page.dataset.url, { op: 'open', id: id }) !== null) { click('didx_open'); }
	}

	/** Review: a page action, then the page is drawn again with the server's message. */
	async function act(op, p) {
		p.op = op;
		var answer = await call(page.dataset.url, p);
		if (answer === null) { return; }
		if (answer.message) {
			try { window.sessionStorage.setItem('didxFlash', JSON.stringify({ m: answer.message, ok: answer.ok })); } catch (e) { /* storage refused */ }
		}
		click('didx_refresh');
	}

	/** Review: one value accepted, corrected or rejected, updated in place. */
	async function decide(id, decision, input) {
		var p = { op: 'decide', value: id, decision: decision };
		if (input) { p.text = input.value; }
		var answer = await call(page.dataset.url, p);
		if (answer === null) { return; }
		var box = byId('didx_v' + id);
		if (box) { box.className = 'field ' + answer.decision; }
		var word = byId('didx_w' + id);
		if (word) { word.textContent = answer.word; }
		var field = byId('didx_i' + id);
		if (field && answer.finalValue !== undefined) { field.value = answer.finalValue; }
	}

	async function next() {
		var answer = await call(page.dataset.url, { op: 'next' });
		if (answer === null) { return; }
		if (answer.none) {
			window.alert('No other document is waiting for review.');
			return;
		}
		click('didx_next');
	}

	function showPage(n) {
		var frame = byId('didx_frame');
		if (frame && window.didxBlob) { frame.src = window.didxBlob + '#page=' + encodeURIComponent(n); }
	}

	document.addEventListener('click', function (e) {
		var b = e.target.closest('[data-didx-op]');
		if (!b || !page) { return; }
		e.preventDefault();
		if (b.dataset.didxConfirm && !window.confirm(b.dataset.didxConfirm)) { return; }
		var op = b.dataset.didxOp;
		var p = params(b);
		switch (op) {
			case 'open': open(p.id || '0'); break;
			case 'upload': click('didx_upload'); break;
			case 'next': next(); break;
			case 'page': showPage(p.page); break;
			case 'decide': decide(p.value, p.decision); break;
			case 'changeType': act('changeType', { type: byId('didx_type').value }); break;
			default: act(op, p);
		}
	});

	document.addEventListener('change', function (e) {
		var input = e.target.closest('[data-didx-decide]');
		if (input && page) { decide(input.dataset.didxDecide, 'CORRECTED', input); }
	});

	// ------------------------------------------------------------------ pages

	function flash() {
		try {
			var f = window.sessionStorage.getItem('didxFlash');
			if (!f) { return; }
			window.sessionStorage.removeItem('didxFlash');
			f = JSON.parse(f);
			var top = document.querySelector('.didx');
			if (!top || !f.m) { return; }
			// the message is data (text, items, one action), never HTML
			var box = el('div', 'msg ' + (f.ok ? 'ok' : 'ko'), f.m.text);
			if (Array.isArray(f.m.items) && f.m.items.length) {
				var ul = el('ul');
				f.m.items.forEach(function (i) { ul.appendChild(el('li', null, i)); });
				box.appendChild(ul);
			}
			if (f.m.action) {
				var b = el('button', 'btn sec small', f.m.action.label);
				b.type = 'button';
				b.dataset.didxOp = f.m.action.op;
				Object.keys(f.m.action.params || {}).forEach(function (k) {
					b.dataset['didx' + k.charAt(0).toUpperCase() + k.substring(1)] = f.m.action.params[k];
				});
				box.appendChild(document.createTextNode(' '));
				box.appendChild(b);
			}
			top.insertBefore(box, top.firstChild);
		} catch (e) { /* nothing to show */ }
	}

	async function showDocument() {
		var viewer = byId('didx_viewer');
		if (!viewer) { return; }
		viewer.textContent = '';
		try {
			var answer = JSON.parse(await ajax(page.dataset.url, { op: 'doc' }));
			if (answer.error) {
				viewer.appendChild(el('div', 'msg ko', answer.error));
				return;
			}
			var bin = window.atob(answer.data);
			var bytes = new Uint8Array(bin.length);
			for (var i = 0; i < bin.length; i++) { bytes[i] = bin.charCodeAt(i); }
			window.didxBlob = URL.createObjectURL(new Blob([bytes], { type: answer.mime }));
			if (answer.mime.indexOf('image/') === 0) {
				var img = el('img');
				img.alt = 'document';
				img.src = window.didxBlob;
				viewer.appendChild(img);
			} else if (answer.mime === 'application/pdf') {
				var frame = el('iframe');
				frame.id = 'didx_frame';
				frame.title = 'document';
				frame.src = window.didxBlob;
				viewer.appendChild(frame);
			} else if (/^text\//.test(answer.mime) || /(json|xml|rfc822)$/.test(answer.mime)) {
				// XML, JSON, CSV, text, e-mail: shown as text (never as HTML), the first 200 KB
				var text = new TextDecoder('utf-8').decode(bytes.subarray(0, 200 * 1024));
				var pre = el('pre', 'textdoc', text + (bytes.length > 200 * 1024 ? '\n…' : ''));
				viewer.appendChild(pre);
				var link = el('a', 'btn sec small', 'Download');
				link.download = answer.name;
				link.href = window.didxBlob;
				viewer.appendChild(link);
			} else {
				var box = el('div', 'msg info', 'This format is not shown here. ');
				var a = el('a', 'btn sec small', 'Download');
				a.download = answer.name;
				a.href = window.didxBlob;
				box.appendChild(a);
				viewer.appendChild(box);
			}
		} catch (e) {
			viewer.textContent = '';
			viewer.appendChild(el('div', 'msg ko', 'The document could not be shown.'));
		}
	}

	/** Review of a document still being read: the page is drawn again once reading ends. */
	function waitForReading() {
		var timer = window.setInterval(async function () {
			var state = await ajax(page.dataset.url, { op: 'state' });
			if (state !== 'READING' && state !== 'RECEIVED') {
				window.clearInterval(timer);
				click('didx_refresh');
			}
		}, 3000);
	}

	/** Upload: the list of documents just uploaded, refreshed while any of them is being read. */
	async function pollUploads() {
		var list = JSON.parse(await ajax(page.dataset.url, { op: 'state' }));
		var table = byId('didx_up');
		if (!table || !Array.isArray(list)) { return; }
		while (table.rows.length > 1) { table.deleteRow(1); }
		var busy = false;
		list.forEach(function (d) {
			busy = busy || d.status === 'READING' || d.status === 'RECEIVED';
			var row = table.insertRow();
			row.insertCell().textContent = d.name;
			row.insertCell().textContent = d.type;
			var status = row.insertCell();
			status.appendChild(el('span', 'st ' + d.status, d.statusLabel));
			if (d.message) { status.appendChild(el('div', 'muted', d.message)); }
			var action = row.insertCell();
			if (d.status === 'READY') {
				var b = el('button', 'btn small', 'Review');
				b.type = 'button';
				b.dataset.didxOp = 'open';
				b.dataset.didxId = String(d.id);
				action.appendChild(b);
			}
		});
		if (busy) { window.setTimeout(pollUploads, 3000); }
	}

	/**
	 * Upload: drag and drop over EBX's own file fields. The dropped (or chosen) files are put, one per field, into the
	 * native file inputs, which are then hidden, so the upload stays EBX's own multipart form with its own size checks.
	 */
	function dropZone() {
		var zone = byId('didx_drop');
		if (!zone) { return; }
		var pick = byId('didx_pick');
		var box = byId('didx_native');
		var inputs = box ? Array.prototype.slice.call(box.querySelectorAll('input[type=file]')) : [];
		if (!inputs.length || typeof DataTransfer === 'undefined') {
			zone.style.display = 'none';
			return;
		}
		inputs.forEach(function (i) {
			var row = i.closest('tr');
			if (row) { row.style.display = 'none'; }
		});
		function put(files) {
			var names = byId('didx_names');
			var list = Array.prototype.slice.call(files);
			names.textContent = '';
			inputs.forEach(function (input, k) {
				var dt = new DataTransfer();
				if (k < list.length) {
					dt.items.add(list[k]);
					names.appendChild(el('div', null, list[k].name + ' · ' + Math.max(1, Math.round(list[k].size / 1024)) + ' KB'));
				}
				input.files = dt.files;
				input.dispatchEvent(new Event('change', { bubbles: true }));
			});
			if (list.length > inputs.length) {
				names.appendChild(el('div', 'muted', 'Only the first ' + inputs.length + ' files are kept: drop the others next.'));
			}
		}
		zone.addEventListener('click', function () { pick.click(); });
		zone.addEventListener('keydown', function (e) {
			if (e.key === 'Enter' || e.key === ' ') {
				e.preventDefault();
				pick.click();
			}
		});
		pick.addEventListener('change', function () { put(pick.files); });
		['dragenter', 'dragover'].forEach(function (n) {
			zone.addEventListener(n, function (e) { e.preventDefault(); zone.classList.add('over'); });
		});
		['dragleave', 'drop'].forEach(function (n) {
			zone.addEventListener(n, function (e) { e.preventDefault(); zone.classList.remove('over'); });
		});
		zone.addEventListener('drop', function (e) {
			if (e.dataTransfer && e.dataTransfer.files) { put(e.dataTransfer.files); }
		});
	}

	function start() {
		page = byId('didx_page');
		dropZone();
		if (!page) { return; }
		var refresh = parseInt(page.dataset.refresh || '0', 10);
		if (refresh > 0) { window.setTimeout(function () { click('didx_open'); }, refresh); }
		switch (page.dataset.page) {
			case 'review':
				flash();
				showDocument();
				break;
			case 'reading':
				waitForReading();
				break;
			case 'upload':
				if (page.dataset.poll === 'true') { pollUploads(); }
				break;
			default:
		}
	}

	if (document.readyState === 'loading') {
		document.addEventListener('DOMContentLoaded', start);
	} else {
		start();
	}
}());
