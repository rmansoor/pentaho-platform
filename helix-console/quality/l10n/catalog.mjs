/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1458: reads and writes the TypeScript text catalogs of the console and the Studio plugins without running them.
 *
 * A catalog file exports one object literal of texts (`export const common = { … }` or `export const en = { … }`),
 * nested to any depth; every leaf is a string literal ('…', "…", a template literal without ${…}, or such literals
 * joined with +). Anything else in the object (a spread, a call, a number) is not a text: it is reported and left
 * alone. Writing replaces string literals and inserts missing keys in place, so comments and layout stay.
 *
 * No dependencies: the Studio plugins and the console run it with plain Node.
 */

/** Where a text or an object sits in the source. */
class Reader {
  constructor(src) {
    this.src = src;
    this.i = 0;
  }
  /** Skips spaces and comments. */
  skip() {
    const s = this.src;
    for (;;) {
      while (this.i < s.length && /\s/.test(s[this.i])) this.i++;
      if (s.startsWith('//', this.i)) {
        const nl = s.indexOf('\n', this.i);
        this.i = nl < 0 ? s.length : nl + 1;
      } else if (s.startsWith('/*', this.i)) {
        const end = s.indexOf('*/', this.i + 2);
        this.i = end < 0 ? s.length : end + 2;
      } else return;
    }
  }
  peek() {
    this.skip();
    return this.src[this.i];
  }
  /** A quoted or template string starting here: its value, or null for a template with ${…}. */
  string() {
    const s = this.src;
    const q = s[this.i];
    let out = '';
    let dynamic = false;
    this.i++;
    while (this.i < s.length && s[this.i] !== q) {
      const c = s[this.i];
      if (c === '\\') {
        const n = s[this.i + 1];
        this.i += 2;
        if (n === 'n') out += '\n';
        else if (n === 't') out += '\t';
        else if (n === 'r') out += '\r';
        else if (n === 'b') out += '\b';
        else if (n === 'f') out += '\f';
        else if (n === 'v') out += '\v';
        else if (n === '0' && !/[0-9]/.test(s[this.i] ?? '')) out += '\0';
        else if (n === 'x') {
          out += String.fromCharCode(parseInt(s.slice(this.i, this.i + 2), 16));
          this.i += 2;
        } else if (n === 'u' && s[this.i] === '{') {
          const end = s.indexOf('}', this.i);
          out += String.fromCodePoint(parseInt(s.slice(this.i + 1, end), 16));
          this.i = end + 1;
        } else if (n === 'u') {
          out += String.fromCharCode(parseInt(s.slice(this.i, this.i + 4), 16));
          this.i += 4;
        } else if (n === '\r' || n === '\n') {
          if (n === '\r' && s[this.i] === '\n') this.i++;
        } else out += n;
      } else if (q === '`' && c === '$' && s[this.i + 1] === '{') {
        dynamic = true;
        let depth = 0;
        for (; this.i < s.length; this.i++) {
          if (s[this.i] === '{') depth++;
          else if (s[this.i] === '}' && --depth === 0) break;
        }
        this.i++;
      } else {
        out += c;
        this.i++;
      }
    }
    this.i++;
    return dynamic ? null : out;
  }
  /** Skips an expression up to a , or } or ] at this depth. */
  skipExpression() {
    const s = this.src;
    let depth = 0;
    while (this.i < s.length) {
      this.skip();
      const c = s[this.i];
      if (c === "'" || c === '"' || c === '`') {
        this.string();
        continue;
      }
      if (c === '{' || c === '(' || c === '[') depth++;
      else if (c === '}' || c === ')' || c === ']') {
        if (depth === 0) return;
        depth--;
      } else if (c === ',' && depth === 0) return;
      this.i++;
    }
  }
  /** A property name: identifier, quoted, or number. */
  key() {
    const c = this.peek();
    if (c === "'" || c === '"') return this.string();
    const m = /^[A-Za-z_$0-9][\w$]*/.exec(this.src.slice(this.i, this.i + 200));
    if (!m) return null;
    this.i += m[0].length;
    return m[0];
  }
}

/**
 * Parses the object literal whose { is at `open`. Fills `texts` (path -> {value, start, end}), `objects`
 * (path -> {open, close, indent}) and `other` (paths whose value is not text). Returns the index after the }.
 */
function parseObject(r, open, prefix, out) {
  r.i = open + 1;
  let lastEnd = null;
  for (;;) {
    const c = r.peek();
    if (c === undefined) throw new Error('unterminated object');
    if (c === '}') {
      out.objects.set(prefix.slice(0, -1), { open, close: r.i, lastEnd });
      r.i++;
      return r.i;
    }
    if (c === ',') {
      r.i++;
      continue;
    }
    const keyStart = r.i;
    if (r.src.startsWith('...', r.i)) {
      r.skipExpression();
      lastEnd = r.i;
      out.other.push(`${prefix}...`);
      continue;
    }
    const name = r.key();
    if (name === null || r.peek() !== ':') {
      // a shorthand property or a method: not a text
      r.i = keyStart;
      r.skipExpression();
      lastEnd = r.i;
      out.other.push(`${prefix}${name ?? '?'}`);
      continue;
    }
    r.i++; // :
    const path = prefix + name;
    const v = r.peek();
    const valueStart = r.i;
    if (v === '{') {
      parseObject(r, r.i, `${path}.`, out);
      lastEnd = r.i;
      continue;
    }
    if (v === "'" || v === '"' || v === '`') {
      let value = r.string();
      let end = r.i;
      // 'a' + 'b'
      for (;;) {
        if (r.peek() !== '+') break;
        r.i++;
        const n = r.peek();
        if (n !== "'" && n !== '"' && n !== '`') break;
        const more = r.string();
        value = value === null || more === null ? null : value + more;
        end = r.i;
      }
      r.i = end;
      const next = r.peek();
      if (value !== null && (next === ',' || next === '}')) {
        out.texts.set(path, { value, start: valueStart, end });
        lastEnd = end;
        continue;
      }
      r.i = end;
    }
    r.skipExpression();
    lastEnd = r.i;
    out.other.push(path);
  }
}

/** The object-literal exports of a source file: [{name, open}], in order. */
function objectExports(src) {
  const r = new Reader(src);
  const found = [];
  const re = /export\s+const\s+([A-Za-z_$][\w$]*)/g;
  let m;
  while ((m = re.exec(src))) {
    // not inside a comment or string: check by reading from the start is costly; catalogs keep exports at the top level
    const lineStart = src.lastIndexOf('\n', m.index) + 1;
    if (/^\s*(\/\/|\*)/.test(src.slice(lineStart, m.index))) continue;
    // the = after an optional type annotation (types may hold <…>, […] and '…', not =)
    let i = m.index + m[0].length;
    let depth = 0;
    for (; i < src.length; i++) {
      const c = src[i];
      if (c === "'" || c === '"') {
        r.i = i;
        r.string();
        i = r.i - 1;
      } else if (c === '<' || c === '(' || c === '[' || c === '{') depth++;
      else if (c === '>' || c === ')' || c === ']' || c === '}') depth--;
      else if (c === '=' && depth <= 0 && src[i + 1] !== '>') break;
      else if (c === ';' && depth <= 0) break;
    }
    if (src[i] !== '=') continue;
    r.i = i + 1;
    if (r.peek() === '{') found.push({ name: m[1], open: r.i });
  }
  return found;
}

/**
 * Reads a catalog file: the texts of its object export named `prefer` ("en" in a Studio plugin's English file, which
 * may export more), else of its first object export. Keys are paths ("header.title"). `reviewed` is the file's
 * marker: false (a machine draft), true, or null (none).
 */
export function readCatalog(src, prefer = 'en') {
  const exports = objectExports(src);
  const e = exports.find((x) => x.name === prefer) ?? exports[0];
  const out = { texts: new Map(), objects: new Map(), other: [] };
  if (e) parseObject(new Reader(src), e.open, '', out);
  const mark = /^export const reviewed\s*=\s*(true|false)\s*;?\s*$/m.exec(src);
  return { export: e?.name ?? null, ...out, reviewed: mark ? mark[1] === 'true' : null };
}

/** The texts of a catalog as a plain map: key -> text. */
export const textsOf = (src) => new Map([...readCatalog(src).texts].map(([k, v]) => [k, v.value]));

/** A string literal in the catalogs' style: single quotes, the text as is apart from \, ' and line ends. */
export function literal(text) {
  return `'${text.replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/\u2028/g, '\\u2028').replace(/\u2029/g, '\\u2029')}'`;
}

const IDENT = /^[A-Za-z_$][\w$]*$/;
const keyLiteral = (k) => (IDENT.test(k) ? k : literal(k));

/** Nested object source for the texts under one missing object: {a: '…', b: {c: '…'}}. */
function nestedSource(entries, indent) {
  const tree = {};
  for (const [path, text] of entries) {
    const parts = path.split('.');
    let node = tree;
    for (const p of parts.slice(0, -1)) node = node[p] ??= {};
    node[parts.at(-1)] = text;
  }
  const emit = (node, pad) =>
    `{\n${Object.entries(node)
      .map(([k, v]) => `${pad}  ${keyLiteral(k)}: ${typeof v === 'string' ? literal(v) : emit(v, `${pad}  `)},`)
      .join('\n')}\n${pad}}`;
  return emit(tree, indent);
}

/** The indentation of the line `index` is on. */
function indentAt(src, index) {
  const lineStart = src.lastIndexOf('\n', index - 1) + 1;
  return /^[ \t]*/.exec(src.slice(lineStart))[0];
}

/**
 * Writes `changes` (key -> text) into a catalog's source: a text that is there is replaced, a missing one is added to
 * its object (or a new nested object is made for it), in the order the English catalog has (`order`, the English
 * keys). Returns the new source. Keys the file can't hold (its object isn't a literal) are returned in `skipped`.
 */
export function writeTexts(src, changes, order = [...changes.keys()]) {
  const cat = readCatalog(src);
  const edits = []; // {at, remove, text}
  const skipped = [];
  const rank = new Map(order.map((k, i) => [k, i]));
  // new texts grouped by the deepest object the file already has
  const additions = new Map(); // object path -> [[relative path, text]]
  for (const [key, text] of changes) {
    const there = cat.texts.get(key);
    if (there) {
      if (there.value !== text) edits.push({ at: there.start, remove: there.end - there.start, text: literal(text) });
      continue;
    }
    const parts = key.split('.');
    let owner = null;
    for (let n = parts.length - 1; n >= 0; n--) {
      const path = parts.slice(0, n).join('.');
      if (cat.objects.has(path)) {
        owner = path;
        break;
      }
      if (cat.texts.has(path)) break; // a text where an object should be
    }
    if (owner === null) {
      skipped.push(key);
      continue;
    }
    const rel = parts.slice(owner ? owner.split('.').length : 0).join('.');
    if (!additions.has(owner)) additions.set(owner, []);
    additions.get(owner).push([rel, text, key]);
  }
  for (const [owner, list] of additions) {
    const obj = cat.objects.get(owner);
    list.sort((a, b) => (rank.get(a[2]) ?? 1e9) - (rank.get(b[2]) ?? 1e9));
    // one property per first segment: a text, or a nested object of several
    const groups = new Map();
    for (const [rel, text] of list) {
      const [head, ...rest] = rel.split('.');
      if (!groups.has(head)) groups.set(head, []);
      groups.get(head).push([rest.join('.'), text]);
    }
    const closeIndent = indentAt(src, obj.close);
    const oneLine = !src.slice(obj.open, obj.close).includes('\n');
    const pad = oneLine ? '' : `${closeIndent}  `;
    const props = [...groups].map(([head, entries]) =>
      entries.length === 1 && entries[0][0] === ''
        ? `${keyLiteral(head)}: ${literal(entries[0][1])}`
        : `${keyLiteral(head)}: ${nestedSource(entries, pad)}`,
    );
    // after the last property, with a comma if it has none
    const lastLine = src.slice(src.lastIndexOf('\n', obj.close - 1) + 1, obj.close);
    const empty = obj.lastEnd === null;
    let needsComma = false;
    let afterComma = null;
    if (!empty) {
      const r = new Reader(src);
      r.i = obj.lastEnd;
      needsComma = r.peek() !== ',';
      if (!needsComma) afterComma = r.i + 1;
    }
    if (oneLine) {
      if (empty) edits.push({ at: obj.open + 1, remove: obj.close - obj.open - 1, text: ` ${props.join(', ')} ` });
      else if (needsComma) edits.push({ at: obj.lastEnd, remove: 0, text: `, ${props.join(', ')}` });
      else edits.push({ at: afterComma, remove: 0, text: ` ${props.join(', ')},` });
    } else {
      if (needsComma) edits.push({ at: obj.lastEnd, remove: 0, text: ',' });
      const at = /^\s*$/.test(lastLine) ? src.lastIndexOf('\n', obj.close - 1) : obj.close;
      const body = props.map((p) => `${pad}${p},`).join('\n');
      edits.push({ at, remove: 0, text: at === obj.close ? `\n${body}\n${closeIndent}` : `\n${body}` });
    }
  }
  edits.sort((a, b) => b.at - a.at);
  let out = src;
  for (const e of edits) out = out.slice(0, e.at) + e.text + out.slice(e.at + e.remove);
  return { source: out, skipped };
}

/** The file's "machine draft" marker set or cleared (CWBA-54): `export const reviewed = false;` and a header line. */
export function setReviewed(src, reviewed, header) {
  const mark = /^export const reviewed\s*=\s*(true|false)\s*;?[ \t]*\r?\n?/m;
  const markWithNote = /\n?(?:\/\*\* A machine draft[^\n]*\*\/\n)?export const reviewed\s*=\s*(true|false)\s*;?[ \t]*\r?\n?/m;
  const note = /^\/\/ Machine (?:translation|draft)[^\n]*\n/m;
  let out = src;
  if (reviewed) {
    out = out.replace(markWithNote, '').replace(note, '');
    return out.replace(/\n{3,}$/, '\n\n').replace(/\n+$/, '\n');
  }
  if (!note.test(out) && header) {
    // after the licence comment, before the imports
    const m = /^\/\*[\s\S]*?\*\/\r?\n/.exec(out);
    const at = m ? m[0].length : 0;
    out = `${out.slice(0, at)}\n// ${header}\n${out.slice(at).replace(/^\n/, '')}`;
  }
  if (mark.test(out)) return out.replace(mark, 'export const reviewed = false;\n');
  return `${out.replace(/\n+$/, '\n')}\n/** A machine draft, not reviewed yet (CWBA-1458: l10n.mjs import). */\nexport const reviewed = false;\n`;
}

/**
 * The argument names a message uses: {name}, {count, plural, …} and those inside plural and select branches; # is
 * not an argument. icu: an apostrophe before { quotes it, as in ICU MessageFormat (the console); the Studio plugins'
 * format() has no quoting, so there "'{value}'" has the argument value.
 */
export function placeholders(text, { icu = false } = {}) {
  const names = new Set();
  const walk = (s) => {
    let i = 0;
    while (i < s.length) {
      const c = s[i];
      if (icu && c === "'" && (s[i + 1] === '{' || s[i + 1] === '}')) {
        const end = s.indexOf("'", i + 1);
        i = end < 0 ? s.length : end + 1;
        continue;
      }
      if (c !== '{') {
        i++;
        continue;
      }
      let depth = 0;
      let j = i;
      for (; j < s.length; j++) {
        if (s[j] === '{') depth++;
        else if (s[j] === '}' && --depth === 0) break;
      }
      const inner = s.slice(i + 1, j);
      const m = /^\s*([\w.]+)\s*(?:,\s*(\w+)\s*(?:,([\s\S]*))?)?$/.exec(inner);
      if (m) {
        names.add(m[1]);
        if (m[3] && /plural|select|selectordinal/.test(m[2])) {
          // branches: key {text} …
          const branches = m[3];
          let k = 0;
          while (k < branches.length) {
            const open = branches.indexOf('{', k);
            if (open < 0) break;
            let d = 0;
            let e = open;
            for (; e < branches.length; e++) {
              if (branches[e] === '{') d++;
              else if (branches[e] === '}' && --d === 0) break;
            }
            walk(branches.slice(open + 1, e));
            k = e + 1;
          }
        }
      }
      i = j + 1;
    }
  };
  walk(text);
  return [...names].sort();
}

/** A short stable hash of an English text, to see later whether it changed (FNV-1a, 8 hex digits). */
export function hashText(text) {
  let h = 0x811c9dc5;
  for (const ch of text) {
    const cp = ch.codePointAt(0);
    h ^= cp & 0xff;
    h = Math.imul(h, 0x01000193);
    h ^= cp >>> 8;
    h = Math.imul(h, 0x01000193);
  }
  return (h >>> 0).toString(16).padStart(8, '0');
}
