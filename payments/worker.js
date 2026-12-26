// SONIQ payments. Secret keys live here, never in the app.
const DAY = 86400000;
const json = (data, status = 200) => new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });

async function hmac(secret, text) {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(text)));
}
const hex = (b) => [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
const base64 = (b) => btoa(String.fromCharCode(...b));
function same(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

const read = async (env, key) => JSON.parse((await env.SONIQ.get(key)) || "null");

// Adds 30 days once per order, however many times the gateway reports it
async function grant(env, id, order) {
  if (order.until) return order.until;
  const current = Number(await env.SONIQ.get(`premium:${order.email}`)) || 0;
  order.until = Math.max(Date.now(), current) + 30 * DAY;
  await env.SONIQ.put(`premium:${order.email}`, String(order.until));
  await env.SONIQ.put(`order:${id}`, JSON.stringify(order));
  return order.until;
}

async function checkout(request, env) {
  const { email, method } = await request.json().catch(() => ({}));
  if (!/^\S+@\S+\.\S+$/.test(email || "")) return json({ error: "Sign in with email first" }, 400);
  const user = email.toLowerCase();
  const base = `${new URL(request.url).origin}/api`;

  if (method === "upi") {
    const amount = Number(env.PRICE_INR);
    if (!(amount > 0)) return json({ error: "UPI price is not set" }, 503);
    const reply = await fetch("https://famgateway.in/api/create-order", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Api-Key": env.FAM_API_KEY },
      body: JSON.stringify({ amount, customer_email: user, webhook_url: `${base}/webhook/famgateway` }),
    });
    const body = await reply.json().catch(() => ({}));
    if (body.status !== "success") return json({ error: "UPI checkout failed" }, 502);
    const id = body.data.order_id;
    await env.SONIQ.put(`order:${id}`, JSON.stringify({ email: user, method, amount }));
    return json({ order: id, url: body.data.checkout_url });
  }

  if (method === "crypto") {
    const amount = Number(env.PRICE_USD);
    if (!(amount > 0)) return json({ error: "Crypto price is not set" }, 503);
    const id = crypto.randomUUID();
    const reply = await fetch("https://api.atlos.io/gateway/rest/Invoice/Create", {
      method: "POST",
      headers: { "Content-Type": "application/json", ApiSecret: env.ATLOS_API_SECRET },
      body: JSON.stringify({ MerchantId: env.ATLOS_MERCHANT_ID, OrderId: id, OrderAmount: amount, OrderCurrency: "USD",
        UserEmail: user, Memo: "SONIQ Premium, 30 days", PostbackUrl: `${base}/webhook/atlos` }),
    });
    const body = await reply.json().catch(() => ({}));
    if (!body.PaymentLink) return json({ error: "Crypto checkout failed" }, 502);
    await env.SONIQ.put(`order:${id}`, JSON.stringify({ email: user, method, amount }));
    return json({ order: id, url: body.PaymentLink });
  }
  return json({ error: "Unknown payment method" }, 400);
}

async function famWebhook(request, env) {
  const raw = await request.text();
  const signature = request.headers.get("X-FamGateway-Signature") || "";
  if (!env.FAM_API_KEY || !same(hex(await hmac(env.FAM_API_KEY, raw)), signature)) return json({ error: "bad signature" }, 401);
  const data = JSON.parse(raw);
  const order = await read(env, `order:${data.order_id}`);
  if (order && order.method === "upi" && data.event === "payment.success" && Number(data.amount) >= order.amount)
    await grant(env, data.order_id, order);
  return json({ ok: true });
}

async function atlosWebhook(request, env) {
  const raw = await request.text();
  const signature = request.headers.get("Signature") || "";
  if (!env.ATLOS_API_SECRET || !same(base64(await hmac(env.ATLOS_API_SECRET, raw)), signature)) return json({ error: "bad signature" }, 401);
  const data = JSON.parse(raw);
  const order = await read(env, `order:${data.OrderId}`);
  if (order && order.method === "crypto" && data.MerchantId === env.ATLOS_MERCHANT_ID && data.Status === 100 &&
      data.OrderCurrency === "USD" && Number(data.OrderAmount) >= order.amount)
    await grant(env, data.OrderId, order);
  return json({ ok: true });
}

async function status(url, env) {
  const id = url.searchParams.get("order") || "";
  const order = await read(env, `order:${id}`);
  if (!order) return json({ error: "Unknown order" }, 404);
  // If the UPI webhook is late, ask FamGateway directly
  if (!order.until && order.method === "upi") {
    const reply = await fetch(`https://famgateway.in/api/verify-order.php?api_key=${encodeURIComponent(env.FAM_API_KEY)}&order_id=${encodeURIComponent(id)}`);
    const body = await reply.json().catch(() => ({}));
    if (body.status === "success" && body.data?.order_id === id && Number(body.data.amount) >= order.amount) await grant(env, id, order);
  }
  return json({ paid: !!order.until, until: order.until || 0 });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const post = request.method === "POST";
    // Served under https://soniq.vampiremart.store/api
    const path = url.pathname.replace(/^\/api(?=\/)/, "");
    if (post && path === "/checkout") return checkout(request, env);
    if (post && path === "/webhook/famgateway") return famWebhook(request, env);
    if (post && path === "/webhook/atlos") return atlosWebhook(request, env);
    if (path === "/status") return status(url, env);
    // For your music server only: is this user premium?
    if (path === "/premium") {
      if (!env.ADMIN_KEY || request.headers.get("X-Admin-Key") !== env.ADMIN_KEY) return json({ error: "forbidden" }, 403);
      const until = Number(await env.SONIQ.get(`premium:${(url.searchParams.get("email") || "").toLowerCase()}`)) || 0;
      return json({ premium: until > Date.now(), until });
    }
    return json({ error: "not found" }, 404);
  },
};
