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

let activePort = null;
function connect() {
    let acked = false;
    const port = browser.runtime.connectNative("jarvisPolicy");
    activePort = port;
    let timer = null;
    if (port.onMessage) {
        port.onMessage.addListener(msg => {
            if (msg && msg.type === "ack") {
                acked = true;
                if (timer !== null && typeof clearTimeout === "function") {
                    clearTimeout(timer);
                    timer = null;
                }
            }
        });
        timer = setTimeout(() => {
            if (!acked && activePort === port) {
                try { if (port.disconnect) port.disconnect(); } catch {}
                connect();
            }
        }, 250);
    }
    port.onDisconnect.addListener(() => {
        if (timer !== null && typeof clearTimeout === "function") {
            clearTimeout(timer);
            timer = null;
        }
        if (activePort === port) setTimeout(connect, 250);
    });
    port.postMessage({ type: "ready", policy: 2 });
}
connect();
