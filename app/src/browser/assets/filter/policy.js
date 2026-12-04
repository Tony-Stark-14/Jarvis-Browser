"use strict";

const trusted = new Set(["example.org", "developer.mozilla.org"]);
browser.webRequest.onBeforeRequest.addListener(request => {
    try {
        const target = new URL(request.url);
        const allowed = request.method === "GET" && target.protocol === "https:" &&
            !target.port && !target.username && !target.password &&
            (trusted.has(target.hostname) &&
                ["main_frame", "stylesheet", "image", "font"].includes(request.type) ||
                target.hostname === "www.google.com" &&
                (request.type === "main_frame" && target.pathname === "/search" ||
                    ["stylesheet", "image", "font", "script", "xmlhttprequest"].includes(request.type)));
        return { cancel: !allowed };
    } catch {
        return { cancel: true };
    }
}, { urls: ["<all_urls>"] }, ["blocking"]);

function connect() {
    const port = browser.runtime.connectNative("jarvisPolicy");
    port.onDisconnect.addListener(() => setTimeout(connect, 500));
    port.postMessage({ type: "ready", policy: 2 });
}
connect();
