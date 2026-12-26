const $ = (id) => document.getElementById(id);
const audio = new Audio();
let S = {}, songs = [], current = null, tab = "Home", shuffle = false, repeat = false, note = "";
let liked = new Set();
try { liked = new Set(JSON.parse(localStorage.getItem("liked") || "[]")); } catch {}
const store = (k, v) => { try { localStorage.setItem(k, v); } catch {} };
const time = (s) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;

// Text always goes in as text, so server data can't inject HTML
function el(tag, props = {}, ...kids) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...kids.filter((k) => k !== null && k !== undefined));
  return node;
}
const btn = (text, click, cls = "btn") => el("button", { className: cls, textContent: text, onclick: click });

function art(song) {
  const box = el("div", { className: "art" });
  if (song.art) box.style.backgroundImage = `url("${encodeURI(song.art)}")`;
  else {
    const hue = ([...song.id.replace(/\D/g, "")].reduce((a, c) => a * 10 + +c, 0) * 47) % 360;
    box.style.background = `radial-gradient(circle at 30% 30%, #ffffff55 0 22%, transparent 23%), linear-gradient(135deg, hsl(${hue} 75% 55%), hsl(${(hue + 70) % 360} 75% 18%))`;
  }
  return box;
}

function demoSongs() {
  const a = ["Midnight", "Neon", "Golden", "Silent", "Electric", "Ocean", "Paper", "Velvet", "Crimson", "Lunar"];
  const b = ["Drive", "Skies", "Echo", "Garden", "Signal", "Rain", "Horizon"];
  const who = ["Demo Aria", "The Placeholders", "Sample Waves", "Mock Avenue", "Test Pilots", "Loop Theory", "Blue Draft"];
  return Array.from({ length: 350 }, (_, i) => ({ id: `demo${i}`, title: `${a[i % 10]} ${b[Math.floor(i / 10) % 7]}${i >= 70 ? " " + (Math.floor(i / 70) + 1) : ""}`, artist: who[i % 7], url: `assets/demo_${i % 6}.m4a`, duration: 24 }));
}

// Shown on Discord only while a song is playing, and only if switched on
const rpcOn = () => { try { return localStorage.getItem("rpc") !== "off"; } catch { return true; } };
function presence() {
  soniq.presence?.(rpcOn() && current && !audio.paused ? { title: current.title, artist: current.artist, position: audio.currentTime, duration: audio.duration || current.duration } : null);
}

function play(song) {
  current = song;
  audio.src = song.url;
  audio.play().catch(() => {});
  draw();
}
function step(by) {
  if (!songs.length) return;
  const i = songs.indexOf(current);
  play(shuffle ? songs[Math.floor(Math.random() * songs.length)] : songs[(i + by + songs.length) % songs.length]);
}
function like(song) {
  liked.has(song.id) ? liked.delete(song.id) : liked.add(song.id);
  store("liked", JSON.stringify([...liked]));
  draw();
}

function table(list) {
  const head = el("div", { className: "row head" }, el("span", { textContent: "#" }), el("span"), el("span", { textContent: "TITLE" }), el("span", { textContent: "ARTIST" }), el("span", { textContent: "TIME" }));
  return el("div", {}, head, ...list.map((s, i) => el("div", { className: "row" + (s === current ? " on" : ""), onclick: () => play(s) },
    el("small", { textContent: String(i + 1).padStart(2, "0") }), art(s),
    el("div", { className: "name" }, el("div", { textContent: s.title }), el("small", { textContent: s.artist })),
    el("small", { textContent: s.artist }), el("small", { textContent: time(s.duration) }),
    el("button", { className: "like" + (liked.has(s.id) ? " on" : ""), textContent: liked.has(s.id) ? "♥" : "♡", onclick: (e) => { e.stopPropagation(); like(s); } }))));
}
const tiles = (list) => el("div", { className: "grid" }, ...list.map((s) => el("div", { className: "tile", onclick: () => play(s) }, art(s), el("div", { textContent: s.title }), el("small", { textContent: s.artist }))));
const title = (kicker, text) => [el("div", { className: "kicker", textContent: kicker }), el("h1", { textContent: text })];
let picks = [];

const pages = {
  Home() {
    const top = songs[0];
    if (!top) return [...title("FOR YOU", "Home"), el("p", { className: "muted", textContent: note || "No songs yet." })];
    return [
      el("div", { className: "hero" }, art(top), el("div", {}, el("div", { className: "kicker", textContent: S.demo ? "FOR YOU · DEMO MIX" : "FOR YOU" }), el("h1", { textContent: top.title }), el("p", { className: "muted", textContent: top.artist }), el("p", {}, btn("▶  Play", () => play(top), "btn main")))),
      el("h2", { textContent: "Listen again" }), tiles(songs.slice(1, 6)),
      el("h2", { textContent: "Song mixes" }), tiles(picks),
    ];
  },
  Discover: () => [...title("FOR YOU", "Discover"), btn("⇄ Shuffle", () => { shuffle = true; step(1); }), el("h2"), table(picks)],
  Library: () => [...title("YOUR LIBRARY", `All songs · ${songs.length}`), table(songs)],
  Favorites: () => [...title("YOUR LIBRARY", "Favorites"), table(songs.filter((s) => liked.has(s.id)))],
  Premium() {
    const active = S.until > Date.now();
    return [...title("ACCOUNT", "Premium"), el("div", { className: "card" },
      el("p", { textContent: active ? `Active until ${new Date(S.until).toLocaleDateString()}` : "30 days of SONIQ Premium" }), el("h2"),
      btn("Pay with UPI", () => buy("upi"), "btn main"), " ", btn("Pay with crypto", () => buy("crypto")),
      el("p", { className: "muted", textContent: S.order ? "Waiting for payment confirmation…" : note }))];
  },
  Settings() {
    const colours = ["#3D91FF", "#4CC3FF", "#E03131", "#7C4DFF", "#6A9E6A", "#E0A030", "#E0507A"];
    return [...title("SYSTEM", "Settings"),
      el("div", { className: "card" }, el("b", { textContent: "Accent colour" }), el("div", {}, ...colours.map((c) => {
        const dot = btn("", () => { accent(c); draw(); }, "dot" + (localStorage.getItem("accent") === c ? " on" : ""));
        dot.style.background = c;
        return dot;
      }))),
      el("div", { className: "card" }, el("b", { textContent: "Discord status" }), el("p", {}, btn(rpcOn() ? "On" : "Off", () => { store("rpc", rpcOn() ? "off" : "on"); presence(); draw(); }))),
      el("div", { className: "card" }, el("b", { textContent: S.demo ? "Demo version with sample songs" : `Signed in as ${S.email}` }), el("p", {}, S.demo ? null : btn("Sign out", async () => { await soniq.logout(); location.reload(); })))];
  },
};
const icons = { Home: "⌂", Discover: "◎", Library: "♫", Favorites: "♡", Premium: "★", Settings: "⚙" };

async function buy(method) {
  note = await soniq.buy(method);
  Object.assign(S, await soniq.status());
  draw();
}
const accent = (c) => { document.documentElement.style.setProperty("--accent", c); store("accent", c); };

function draw() {
  const names = Object.keys(pages).filter((n) => !(S.demo && n === "Premium"));
  $("side").replaceChildren(...names.map((n) => el("button", { className: n === tab ? "on" : "", onclick: () => { tab = n; $("search").value = ""; draw(); $("page").scrollTop = 0; } }, el("b", { textContent: icons[n] }), el("span", { textContent: n }))));
  const q = $("search").value.trim().toLowerCase();
  const top = $("page").scrollTop;
  $("page").replaceChildren(...(q ? [...title("SEARCH", `Results for “${q}”`), table(songs.filter((s) => `${s.title} ${s.artist}`.toLowerCase().includes(q)))] : pages[tab]()));
  $("page").scrollTop = top;
  $("now").replaceChildren(...(current ? [art(current), el("div", { className: "name" }, el("div", { textContent: current.title }), el("small", { textContent: current.artist }))] : []));
  $("shuffle").className = shuffle ? "on" : "";
  $("repeat").className = repeat ? "on" : "";
}

$("menu").onclick = () => document.body.classList.toggle("mini");
$("search").oninput = draw;
$("play").onclick = () => (current ? (audio.paused ? audio.play() : audio.pause()) : step(1));
$("prev").onclick = () => step(-1);
$("next").onclick = () => step(1);
$("shuffle").onclick = () => { shuffle = !shuffle; draw(); };
$("repeat").onclick = () => { repeat = !repeat; draw(); };
$("volume").oninput = (e) => (audio.volume = e.target.value / 100);
$("seek").oninput = (e) => { if (audio.duration) audio.currentTime = (e.target.value / 1000) * audio.duration; };
audio.onplaying = () => { $("play").textContent = "⏸"; presence(); };
audio.onplay = () => ($("play").textContent = "⏸");
audio.onseeked = presence;
audio.onpause = () => { $("play").textContent = "▶"; presence(); };
audio.onended = () => (repeat ? play(current) : step(1));
audio.ontimeupdate = () => {
  $("pos").textContent = time(audio.currentTime);
  $("dur").textContent = time(audio.duration || 0);
  $("seek").value = audio.duration ? (audio.currentTime / audio.duration) * 1000 : 0;
};
document.onkeydown = (e) => {
  if (e.ctrlKey && e.key === "f") { e.preventDefault(); $("search").focus(); }
  else if (e.code === "Space" && e.target.tagName !== "INPUT") { e.preventDefault(); $("play").click(); }
};

async function start() {
  S = await soniq.state();
  accent(localStorage.getItem("accent") || "#3D91FF");
  if (!S.signedIn) return login();
  $("login").hidden = true;
  songs = S.demo ? demoSongs() : await soniq.songs();
  if (!songs) { songs = []; note = "Couldn't load songs from the server."; }
  picks = [...songs].sort(() => Math.random() - 0.5).slice(0, 12);
  draw();
  setInterval(async () => {
    if (!S.order) return;
    Object.assign(S, await soniq.status());
    if (!S.order && tab === "Premium") draw();
  }, 5000);
}

function login() {
  let create = false;
  const email = el("input", { type: "email", placeholder: "Email" });
  const password = el("input", { type: "password", placeholder: "Password (6+ characters)" });
  const message = el("p", { className: "muted" });
  const go = btn("Sign in", async () => {
    if (!email.value.includes("@") || password.value.length < 6) return (message.textContent = "Enter your email and a password of 6+ characters");
    message.textContent = "Please wait…";
    const error = await soniq.login(email.value.trim(), password.value, create);
    if (error) message.textContent = error;
    else start();
  }, "btn main");
  const swap = btn("Create an account", () => { create = !create; go.textContent = create ? "Create account" : "Sign in"; swap.textContent = create ? "I already have an account" : "Create an account"; }, "muted");
  password.onkeydown = (e) => { if (e.key === "Enter") go.click(); };
  $("login").replaceChildren(el("h1", { textContent: "SONIQ" }), email, password, go, message, swap);
  $("login").hidden = false;
}
start();
