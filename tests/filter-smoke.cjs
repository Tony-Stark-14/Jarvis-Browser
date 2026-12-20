const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');

let inspect;
let ready;
vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../app/src/browser/assets/filter/policy.js'), 'utf8'), {
    URL,
    setTimeout,
    browser: {
        webRequest: { onBeforeRequest: { addListener(fn) { inspect = fn; } } },
        runtime: {
            connectNative() {
                return { onDisconnect: { addListener() {} }, postMessage(data) { ready = data.policy; } };
            }
        }
    }
});

assert.equal(ready, 2);
for (const url of [
    'https://youtube.com/',
    'https://m.youtube.com/watch?v=1',
    'https://youtu.be/abc',
    'https://youtube-nocookie.com/embed/abc',
    'https://facebook.com/',
    'https://fb.watch/abc',
    'https://instagram.com/',
    'https://reddit.com/',
    'https://pornhub.com/',
    'https://www.xvideos.com/',
    'https://xnxx.com/',
    'https://xhamster.com/',
    'https://onlyfans.com/',
    'https://chaturbate.com/',
    'https://site.xxx/',
    'https://free-porn.example/',
    'https://sex.com/',
    'https://www.google.com/url?q=https://youtube.com',
    'https://test@example.org/',
    'http://127.0.0.1/',
    'http://localhost/',
    'http://192.168.1.1/'
]) {
    assert.equal(inspect({url, type: 'main_frame', method: 'GET'}).cancel, true, url);
}
for (const req of [
    {url: 'https://example.org/', type: 'main_frame', method: 'GET'},
    {url: 'http://example.org/', type: 'main_frame', method: 'GET'},
    {url: 'https://example.org/?tag[0]=a|b', type: 'main_frame', method: 'GET'},
    {url: 'https://www.dhamma.org/en/index', type: 'main_frame', method: 'GET'},
    {url: 'https://en.wikipedia.org/wiki/Vipassana', type: 'main_frame', method: 'GET'},
    {url: 'https://sussex.ac.uk/', type: 'main_frame', method: 'GET'},
    {url: 'https://analytics.google.com/g/collect', type: 'xmlhttprequest', method: 'POST'},
    {url: 'https://example.org/app.js', type: 'script', method: 'GET'},
    {url: 'https://cdn.example.net/style.css', type: 'stylesheet', method: 'GET'},
    {url: 'https://www.google.com/search?q=vipassana', type: 'main_frame', method: 'GET'},
    {url: 'https://www.google.com/xjs/test.js', type: 'script', method: 'GET'}
]) {
    assert.equal(inspect(req).cancel, false, req.url);
}
assert.equal(inspect({url: 'https://www.youtube.com/embed/123', type: 'sub_frame', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'https://www.pornhub.com/embed/123', type: 'sub_frame', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'blob:https://example.org/550e8400-e29b-41d4-a716-446655440000', type: 'other', method: 'GET'}).cancel, false);
assert.equal(inspect({url: 'blob:https://youtube.com/550e8400-e29b-41d4-a716-446655440000', type: 'other', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'blob:https://pornhub.com/1234', type: 'other', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'data:text/html,<script>alert(1)</script>', type: 'main_frame', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'javascript:alert(1)', type: 'main_frame', method: 'GET'}).cancel, true);
console.log('WebExtension request policy passed');
