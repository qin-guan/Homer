// The browser's side of the dashboard. The server sends the whole of #home whenever something changes, and it is
// morphed into place. This script owns what the server can't know: the clock, open sheets, and whatever a finger is
// doing. Anything it writes into #home is protected from the morph in `morphOptions`.

"use strict";

const PENDING_TIMEOUT = 6000;
const BLIND_TARGET_TIMEOUT = 45000;
const SHEET_IDLE_TIMEOUT = 120000;
const STACK_IDLE_TIMEOUT = 45000;
const NOTICE_DURATION = 5000;

// The server sends something at least every 15 seconds.
const SILENCE_TIMEOUT = 45000;
const RECONNECT_DELAY = 5000;

const $ = selector => document.querySelector(selector);
const $$ = selector => document.querySelectorAll(selector);

// ---------------------------------------------------------------- time

const pad = n => String(n).padStart(2, "0");
const setText = (el, text) => {
    if (el.textContent !== text) el.textContent = text;
};

function tick() {
    const now = new Date();
    for (const el of $$("[data-clock]")) setText(el, `${pad(now.getHours())}:${pad(now.getMinutes())}`);
    for (const el of $$("[data-countdown]")) {
        const seconds = Math.max(0, Math.round((Date.parse(el.dataset.countdown) - now) / 1000));
        setText(el, `${pad(Math.floor(seconds / 60))}:${pad(seconds % 60)}`);
    }
    settlePending();
    settleBlinds();
    if (document.body.dataset.sheet && Date.now() - lastInteraction > SHEET_IDLE_TIMEOUT) closeSheet();
}

// ---------------------------------------------------------------- morphing

const morphOptions = {
    morphStyle: "outerHTML",
    callbacks: {
        beforeNodeMorphed(from, to) {
            if (from.nodeType !== Node.ELEMENT_NODE || to.nodeType !== Node.ELEMENT_NODE) return true;
            if (from.id === "notice" || (from.matches("[data-clock]") && to.matches("[data-clock]"))) return false;
            // Ticking already, so the server's placeholder would only flicker.
            if (from.dataset.countdown && to.dataset.countdown) to.textContent = from.textContent;
            return !from.querySelector(":scope > .blind__track.is-dragging");
        },
        beforeAttributeUpdated(name, el) {
            return !((name === "class" || name === "style") && el.matches(".blind__track, .dot"));
        },
    },
};

function show(html) {
    Idiomorph.morph($("#home"), html, morphOptions);
    settlePending();
    settleBlinds();
    updateDots();
    tick();
}

// ---------------------------------------------------------------- connection

let events;
let lastEvent = Date.now();

function connect() {
    if (events) events.close();
    lastEvent = Date.now();
    // The query string has the secret, and what to show.
    events = new EventSource(`/events${location.search}`);
    events.onopen = () => notify("");
    events.onerror = () => notify("连接中断，正在重新连接…", Infinity);
    const on = (name, handle) => events.addEventListener(name, e => {
        lastEvent = Date.now();
        handle(e.data);
    });
    on("home", show);
    on("ping", () => {});
    // The hub is a kiosk that nobody reloads: pick up a new version by itself.
    on("version", version => {
        if (version !== document.body.dataset.version) location.reload();
    });
}

function watchConnection() {
    // EventSource retries by itself, but not after an HTTP error, and it doesn't notice a connection that went silent.
    const closed = events.readyState === EventSource.CLOSED;
    if (closed || Date.now() - lastEvent > SILENCE_TIMEOUT) connect();
}

// ---------------------------------------------------------------- actions

let noticeTimer;

function notify(text, duration = NOTICE_DURATION) {
    clearTimeout(noticeTimer);
    setText($("#notice"), text);
    if (text && duration !== Infinity) noticeTimer = setTimeout(() => notify(""), duration);
}

async function perform(action) {
    try {
        const response = await fetch("/actions", {
            method: "POST",
            headers: { "X-Homer-Secret": new URLSearchParams(location.search).get("secret") || "" },
            body: typeof action === "string" ? action : JSON.stringify(action),
        });
        if (response.ok) return true;
    } catch {
        // Offline: reported below like any other failure.
    }
    notify("操作失败，请再试一次");
    return false;
}

// A tapped tile pulses until Home Assistant reports the new state, or gives up after a few seconds.
const pending = new Map();

function settlePending() {
    for (const [id, { pressed, at }] of pending) {
        const tile = document.getElementById(id);
        const waiting = tile && tile.getAttribute("aria-pressed") === pressed && Date.now() - at < PENDING_TIMEOUT;
        if (!waiting) pending.delete(id);
        if (tile) tile.classList.toggle("is-pending", Boolean(waiting));
    }
}

async function press(button) {
    const isTile = button.matches(".tile");
    if (isTile) {
        pending.set(button.id, { pressed: button.getAttribute("aria-pressed"), at: Date.now() });
        settlePending();
    }

    const action = JSON.parse(button.dataset.action);
    if (action.type === "move-blinds") action.blinds.forEach(blind => aimBlind(blind, action.position / 3));
    if (action.type === "stop-blinds" || action.type === "calibrate-blinds") blindTargets.clear();
    settleBlinds();

    if (!await perform(button.dataset.action) && isTile) {
        const entry = pending.get(button.id);
        if (entry) entry.at = 0;
        settlePending();
    }
}

// ---------------------------------------------------------------- sheets

let lastInteraction = Date.now();

function openSheet(name) {
    document.body.dataset.sheet = name;
}

function closeSheet() {
    delete document.body.dataset.sheet;
}

document.addEventListener("pointerdown", () => { lastInteraction = Date.now(); }, { passive: true });

document.addEventListener("click", e => {
    // The innermost one wins, so a button on a card that opens a sheet doesn't open it.
    const el = e.target.closest("[data-action], [data-open], [data-close], .sheet");
    if (!el) return;
    if (el.dataset.action) press(el);
    else if (el.dataset.open) openSheet(el.dataset.open);
    else if ("close" in el.dataset) closeSheet();
});

document.addEventListener("keydown", e => {
    if (e.key === "Escape") closeSheet();
});

// ---------------------------------------------------------------- blinds

// Where each blind was sent, from 0 (open) to 1 (closed), until it gets there or takes too long.
const blindTargets = new Map();

function aimBlind(blind, target) {
    blindTargets.set(blind, { target, at: Date.now() });
}

function settleBlinds() {
    for (const el of $$("[data-blind]")) {
        const blind = Number(el.dataset.blind);
        const track = el.querySelector(".blind__track");
        const aim = blindTargets.get(blind);
        const moving = aim && Math.abs(Number(el.dataset.value) - aim.target) >= .04 &&
            Date.now() - aim.at < BLIND_TARGET_TIMEOUT;
        if (aim && !moving) blindTargets.delete(blind);
        if (moving) track.style.setProperty("--target", aim.target.toFixed(3));
        track.classList.toggle("has-target", Boolean(moving));
    }
}

function describeBlind(value) {
    const percent = Math.round(value * 100);
    return percent <= 2 ? "全开" : percent >= 98 ? "全关" : `关 ${percent}%`;
}

function dragBlind(track, e) {
    const rect = track.getBoundingClientRect();
    const value = Math.min(1, Math.max(0, (e.clientY - rect.top) / rect.height));
    track.style.setProperty("--drag", value.toFixed(3));
    setText(track.parentElement.querySelector("small"), describeBlind(value));
    return value;
}

document.addEventListener("pointerdown", e => {
    const track = e.target.closest(".blind__track");
    if (!track) return;
    track.setPointerCapture(e.pointerId);
    track.classList.add("is-dragging");
    dragBlind(track, e);
});

document.addEventListener("pointermove", e => {
    const track = e.target.closest(".blind__track.is-dragging");
    if (track) dragBlind(track, e);
});

// Only where the finger lets go is sent.
document.addEventListener("pointerup", async e => {
    const track = e.target.closest(".blind__track.is-dragging");
    if (!track) return;
    const value = dragBlind(track, e);
    const blind = Number(track.parentElement.dataset.blind);
    track.classList.remove("is-dragging");
    aimBlind(blind, value);
    settleBlinds();
    if (!await perform({ type: "move-blinds", blinds: [blind], position: value * 3 })) {
        blindTargets.delete(blind);
        settleBlinds();
    }
});

document.addEventListener("pointercancel", e => {
    const track = e.target.closest(".blind__track.is-dragging");
    if (track) track.classList.remove("is-dragging");
});

// ---------------------------------------------------------------- smart stack

let stackIdle;

function updateDots() {
    const stack = $("#stack");
    if (!stack) return;
    const page = Math.round(stack.scrollTop / Math.max(1, stack.clientHeight));
    $$(".dot").forEach((dot, i) => dot.classList.toggle("is-active", i === page));
}

// Scroll events don't bubble, but they can be captured. The stack drifts back to the most relevant page after a while.
document.addEventListener("scroll", e => {
    if (e.target.id !== "stack") return;
    updateDots();
    clearTimeout(stackIdle);
    if (e.target.scrollTop > 0) {
        stackIdle = setTimeout(() => e.target.scrollTo({ top: 0, behavior: "smooth" }), STACK_IDLE_TIMEOUT);
    }
}, { capture: true, passive: true });

// ---------------------------------------------------------------- start

updateDots();
tick();
setInterval(tick, 1000);
connect();
setInterval(watchConnection, RECONNECT_DELAY);
