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
    'http://example.org/',
    'https://youtube.com/',
    'https://example.org.example.com/',
    'https://test@example.org/',
    'https://example.org:444/',
    'wss://example.org/'
]) {
    assert.equal(inspect({url, type: 'main_frame', method: 'GET'}).cancel, true, url);
}
assert.equal(inspect({url: 'https://example.org/', type: 'main_frame', method: 'GET'}).cancel, false);
assert.equal(inspect({url: 'https://example.org/', type: 'main_frame', method: 'POST'}).cancel, true);
assert.equal(inspect({url: 'https://example.org/', type: 'script', method: 'GET'}).cancel, true);
console.log('WebExtension request policy passed');

assert.equal(inspect({url: 'https://www.google.com/search?q=android', type: 'main_frame', method: 'GET'}).cancel, false);
assert.equal(inspect({url: 'https://www.google.com/url?q=https://youtube.com', type: 'main_frame', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'https://www.google.com.evil.example/search?q=android', type: 'main_frame', method: 'GET'}).cancel, true);
assert.equal(inspect({url: 'https://www.google.com/xjs/test.js', type: 'script', method: 'GET'}).cancel, false);
assert.equal(inspect({url: 'https://tracker.example/script.js', type: 'script', method: 'GET'}).cancel, true);
