"use strict";

const trusted = new Set(["example.org", "developer.mozilla.org"]);
browser.webRequest.onBeforeRequest.addListener(request => {
    try {
        const target = new URL(request.url);
        const allowed = request.method === "GET" && target.protocol === "https:" &&
            !target.port && !target.username && !target.password && trusted.has(target.hostname) &&
            (request.type === "main_frame" || request.type === "stylesheet" ||
                request.type === "image" || request.type === "font");
        return { cancel: !allowed };
    } catch {
        return { cancel: true };
    }
}, { urls: ["<all_urls>"] }, ["blocking"]);

function connect() {
    const port = browser.runtime.connectNative("jarvisPolicy");
    port.onDisconnect.addListener(() => setTimeout(connect, 500));
    port.postMessage({ type: "ready", policy: 1 });
}
connect();
