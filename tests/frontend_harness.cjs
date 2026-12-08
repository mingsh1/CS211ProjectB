const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
class Element {
  constructor(tag = 'div') {
    this.tagName = tag.toUpperCase(); this.children = []; this.attrs = {}; this.handlers = {};
    this.value = ''; this.checked = false; this.hidden = false; this.open = false; this._text = '';
    this.style = {setProperty(key, value) {this[key] = value;}};
  }
  set textContent(value) {this._text = String(value); this.children = [];}
  get textContent() {return this._text + this.children.map(c => typeof c === 'string' ? c : c.textContent).join('');}
  append(...items) {this.children.push(...items);}
  replaceChildren(...items) {this._text = ''; this.children = items;}
  setAttribute(key, value) {this.attrs[key] = String(value);}
  addEventListener(key, handler) {this.handlers[key] = handler;}
}
function createHarness({native, sourceTransform = source => source} = {}) {
  const html = fs.readFileSync(path.join(__dirname, '../backend/web/index.html'), 'utf8');
  const elements = new Map();
  for (const match of html.matchAll(/<([\w-]+)\b([^>]*\bid="([^"]+)"[^>]*)>/g)) {
    if (elements.has(match[3])) throw Error('Duplicate ID: ' + match[3]);
    const node = new Element(match[1]); node.hidden = /\bhidden\b/.test(match[2]);
    elements.set(match[3], node);
  }
  const element = id => {if (!elements.has(id)) throw Error('Missing HTML element: ' + id); return elements.get(id);};
  element('mode').value = 'trace'; element('workload').value = 'W1';
  const calls = [];
  const sandbox = {
    window: {ProjectB: native}, document: {getElementById: element, createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)},
    sessionStorage: {getItem: () => '', setItem() {}}, setInterval() {}, setTimeout() {}, console,
    Option: function(text, value) {const e = new Element('option'); e.textContent = text; e.value = value; return e;},
    fetch: async (url, options) => {calls.push({url, options}); throw Error('Unexpected request: ' + url);}
  };
  vm.createContext(sandbox);
  vm.runInContext(fs.readFileSync(path.join(__dirname, "../backend/web/phone_timeline.js"), "utf8"), sandbox);
  vm.runInContext(sourceTransform(fs.readFileSync(path.join(__dirname, '../backend/web/app.js'), 'utf8')), sandbox);
  return {sandbox, element, calls, run: code => vm.runInContext(code, sandbox), html};
}
const walk = node => node instanceof Element ? [node, ...node.children.flatMap(walk)] : [];
module.exports = {createHarness, walk};
