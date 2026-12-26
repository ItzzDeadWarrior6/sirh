// Discord Rich Presence over the local Discord app's pipe. No user token involved.
const net = require("net");
const CLIENT_ID = ""; // Application ID from discord.com/developers
let socket = null, ready = false, latest = null, nonce = 0;

function send(op, data) {
  const body = Buffer.from(JSON.stringify(data));
  const head = Buffer.alloc(8);
  head.writeInt32LE(op, 0);
  head.writeInt32LE(body.length, 4);
  socket.write(Buffer.concat([head, body]));
}
const flush = () => ready && send(1, { cmd: "SET_ACTIVITY", args: { pid: process.pid, activity: latest }, nonce: String(++nonce) });
const pipe = (i) => (process.platform === "win32" ? `\\\\?\\pipe\\discord-ipc-${i}` : `${process.env.XDG_RUNTIME_DIR || "/tmp"}/discord-ipc-${i}`);

function connect(id, i = 0) {
  if (i > 9) { socket = null; return; } // Discord isn't running; try again on the next song
  const s = net.createConnection(pipe(i));
  socket = s;
  let open = false, buffer = Buffer.alloc(0);
  s.on("connect", () => { open = true; send(0, { v: 1, client_id: id }); });
  s.on("data", (chunk) => {
    buffer = Buffer.concat([buffer, chunk]);
    while (buffer.length >= 8 && buffer.length >= 8 + buffer.readInt32LE(4)) {
      const length = buffer.readInt32LE(4);
      const message = JSON.parse(buffer.subarray(8, 8 + length).toString());
      buffer = buffer.subarray(8 + length);
      if (message.evt === "READY") { ready = true; flush(); }
    }
  });
  s.on("error", () => {});
  s.on("close", () => {
    ready = false;
    if (socket !== s) return;
    if (open) socket = null;
    else connect(id, i + 1);
  });
}

// song = { title, artist, position, duration } while playing, or null to clear
function presence(song, id = CLIENT_ID) {
  if (!id) return;
  const clip = (t) => String(t).slice(0, 128).padEnd(2, " ");
  latest = song && {
    type: 2,
    details: clip(song.title),
    state: clip(song.artist),
    timestamps: song.duration > 0 ? { start: Date.now() - Math.floor(song.position * 1000), end: Date.now() + Math.floor((song.duration - song.position) * 1000) } : undefined,
  };
  if (socket) flush();
  else if (latest) connect(id);
}
module.exports = { presence };
