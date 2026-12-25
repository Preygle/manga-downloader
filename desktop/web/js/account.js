// Username + password accounts and sync, over Firebase's REST APIs (the same accounts and data as the
// Android app; see android/.../account/FirebaseClient.kt).
//
// The account's document is users/{uid} and MangaBinder uses only its `manga` field, so another app of
// the same Firebase project can keep its own data beside it.
import { applyRemote, mergedWith, onChange, snapshot } from "./store.js";
import { canonical, normalize, VERSION } from "./syncdata.js";

const SESSION = "account";
const USERNAME = /^[a-z0-9._-]{3,30}$/;
/** The same as on Android and in KintounTV: account addresses are derived from it, so it can't change. */
const toEmail = (name) => (name.includes("@") ? name : `${name}@users.anilab.app`);

let config = null;
let session = null; // { uid, username, refreshToken, idToken, expiresAt }
let running = null;
let again = false;
let sent = "";
let timer = null;
let due = 0;
const listeners = new Set();

export const state = { username: null, syncing: false, lastSync: 0, error: null };
export const accountsEnabled = () => !!config;

export function onState(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
function setState(change) {
  Object.assign(state, change);
  listeners.forEach((l) => l());
}

export class AccountError extends Error {}
class SignedOut extends Error {}

function saveSession(next) {
  session = next;
  if (next) localStorage.setItem(SESSION, JSON.stringify({ uid: next.uid, username: next.username, refreshToken: next.refreshToken }));
  else localStorage.removeItem(SESSION);
}

export function initAccount({ firebaseKey, firebaseProject, firebaseHost }) {
  if (!firebaseKey || !firebaseProject) return;
  const at = (host) => (firebaseHost ? `${firebaseHost}/${host}` : `https://${host}`);
  config = {
    key: firebaseKey,
    auth: at("identitytoolkit.googleapis.com/v1"),
    token: at("securetoken.googleapis.com/v1/token"),
    documents: `${firebaseHost || "https://firestore.googleapis.com"}/v1/projects/${firebaseProject}/databases/(default)/documents`,
  };
  try {
    session = JSON.parse(localStorage.getItem(SESSION));
  } catch {
    session = null;
  }
  if (session) setState({ username: session.username });

  // The library syncs soon after a change; reading, which changes all the time, in batches
  onChange((what) => {
    if (what === "library") schedule(3000);
    if (what === "progress") schedule(15000);
  });
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "visible") schedule(500);
    else if (canonical(snapshot()) !== sent) sync();
  });
  window.addEventListener("focus", () => Date.now() - state.lastSync > 10000 && schedule(500));
  window.addEventListener("online", () => schedule(1000));
  setInterval(() => document.visibilityState === "visible" && sync(), 60000);
  sync();
}

const ERRORS = {
  EMAIL_EXISTS: "That username is already taken.",
  INVALID_LOGIN_CREDENTIALS: "Wrong username or password.",
  INVALID_PASSWORD: "Wrong username or password.",
  EMAIL_NOT_FOUND: "Wrong username or password.",
  WEAK_PASSWORD: "The password must be at least 6 characters.",
  INVALID_EMAIL: "That username or email isn't valid.",
  USER_DISABLED: "This account has been disabled.",
  TOO_MANY_ATTEMPTS_TRY_LATER: "Too many attempts. Try again in a few minutes.",
};

async function auth(path, body) {
  let res;
  try {
    res = await fetch(`${config.auth}/${path}?key=${config.key}`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  } catch {
    throw new AccountError("Can't reach the sign-in service. Check your connection.");
  }
  const reply = await res.json().catch(() => ({}));
  if (res.ok) return reply;
  const code = reply.error?.message ?? String(res.status);
  throw new AccountError(ERRORS[code.split(" ")[0]] ?? `Couldn't sign in (${code}).`);
}

const expiry = (seconds) => Date.now() + Number(seconds || 3600) * 1000;

export async function signIn(username, password, create) {
  const name = username.trim().toLowerCase();
  if (!name.includes("@") && !USERNAME.test(name)) throw new AccountError("Usernames are 3 to 30 characters: letters, numbers, dots, dashes or underscores.");
  const r = await auth(create ? "accounts:signUp" : "accounts:signInWithPassword", { email: toEmail(name), password, returnSecureToken: true });
  saveSession({ uid: r.localId, username: name, refreshToken: r.refreshToken, idToken: r.idToken, expiresAt: expiry(r.expiresIn) });
  setState({ username: name, error: null, lastSync: 0 });
  sync();
}

export const sendPasswordReset = (email) => auth("accounts:sendOobCode", { requestType: "PASSWORD_RESET", email: email.trim().toLowerCase() });

/** Everything stays on this PC; it just stops syncing. */
export function signOut(error = null) {
  saveSession(null);
  setState({ username: null, syncing: false, lastSync: 0, error });
}

async function freshToken(account) {
  if (account.idToken && account.expiresAt > Date.now() + 60000) return account.idToken;
  const res = await fetch(`${config.token}?key=${config.key}`, {
    method: "POST",
    body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: account.refreshToken }),
  });
  if ([400, 401, 403].includes(res.status)) throw new SignedOut();
  if (!res.ok) throw new AccountError(`Sync failed (${res.status}). Try again later.`);
  const r = await res.json();
  Object.assign(account, { idToken: r.id_token, refreshToken: r.refresh_token, expiresAt: expiry(r.expires_in) });
  if (session === account) saveSession(account);
  return account.idToken;
}

async function read(account) {
  const res = await fetch(`${config.documents}/users/${account.uid}`, { headers: { Authorization: `Bearer ${await freshToken(account)}` } });
  if (res.status === 404) return null;
  if (!res.ok) throw new AccountError(`Sync failed (${res.status}). Try again later.`);
  const raw = (await res.json()).fields?.manga?.stringValue;
  if (!raw) return null;
  const data = JSON.parse(raw);
  // Never write over data in a newer format than this version understands
  if ((data.v ?? 1) > VERSION) throw new AccountError("Update MangaBinder to keep syncing with your other devices.");
  return normalize(data);
}

async function write(account, data) {
  const res = await fetch(`${config.documents}/users/${account.uid}?updateMask.fieldPaths=manga&updateMask.fieldPaths=mangaUpdatedAt`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${await freshToken(account)}` },
    body: JSON.stringify({ fields: { manga: { stringValue: JSON.stringify(data) }, mangaUpdatedAt: { integerValue: String(Date.now()) } } }),
  });
  if (!res.ok) throw new AccountError(`Sync failed (${res.status}). Try again later.`);
}

function schedule(delay) {
  if (!session || (timer && due <= Date.now() + delay)) return;
  clearTimeout(timer);
  due = Date.now() + delay;
  timer = setTimeout(sync, delay);
}

/** Brings this PC and the account to the same state. A call during a sync runs another one after it. */
export function sync() {
  clearTimeout(timer);
  timer = null;
  if (!session) return Promise.resolve();
  if (running) {
    again = true;
    return running;
  }
  running = run(session).finally(() => {
    running = null;
    if (again) (again = false), sync();
  });
  return running;
}

async function run(account) {
  const report = (change) => session === account && setState(change);
  report({ syncing: true });
  try {
    const remote = await read(account);
    if (session !== account) return; // signed out meanwhile
    if (remote) applyRemote(remote);
    const local = canonical(snapshot());
    const merged = mergedWith(remote);
    if (canonical(merged) !== canonical(remote)) await write(account, merged);
    sent = local;
    report({ syncing: false, lastSync: Date.now(), error: null });
  } catch (e) {
    if (e instanceof SignedOut) {
      if (session === account) signOut("Please sign in again. Your password may have changed.");
    } else if (e instanceof AccountError) report({ syncing: false, error: e.message });
    else if (e instanceof TypeError) report({ syncing: false, error: "Offline. It will sync when you're back online." });
    else report({ syncing: false, error: "Sync failed. Try again later." });
  }
}
