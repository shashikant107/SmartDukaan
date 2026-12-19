const FIREBASE_CERTS_URL = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";
const json = (data, status = 200) => new Response(JSON.stringify(data), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });
const now = () => Math.floor(Date.now() / 1000);
const b64url = (s) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - s.length % 4) % 4)), c => c.charCodeAt(0));
let certCache = { expires: 0, keys: {} };

async function verifyFirebaseToken(request, env) {
  const header = request.headers.get("authorization") || "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (!token || !env.FIREBASE_PROJECT_ID) throw new Error("Sign in required.");
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Invalid sign-in token.");
  const head = JSON.parse(new TextDecoder().decode(b64url(parts[0])));
  const claims = JSON.parse(new TextDecoder().decode(b64url(parts[1])));
  if (head.alg !== "RS256" || !head.kid) throw new Error("Invalid sign-in token.");
  if (claims.aud !== env.FIREBASE_PROJECT_ID ||
      claims.iss !== "https://securetoken.google.com/" + env.FIREBASE_PROJECT_ID ||
      !claims.sub || (claims.user_id && claims.sub !== claims.user_id) ||
      !claims.exp || claims.exp <= now() || !claims.iat || claims.iat > now() + 60) {
    throw new Error("Sign-in token expired or invalid.");
  }
  if (certCache.expires < Date.now() || !certCache.keys[head.kid]) {
    const response = await fetch(FIREBASE_CERTS_URL);
    if (!response.ok) throw new Error("Could not verify sign-in right now.");
    const keys = await response.json();
    const cacheControl = response.headers.get("cache-control") || "";
    const maxAge = Number((cacheControl.match(/max-age=(\d+)/) || [])[1] || 300);
    certCache = { expires: Date.now() + Math.min(maxAge, 3600) * 1000, keys };
  }
  const cert = certCache.keys[head.kid];
  if (!cert) throw new Error("Sign-in key not recognized.");
  const pem = cert.replace(/-----BEGIN CERTIFICATE-----|-----END CERTIFICATE-----|\s/g, "");
  const der = b64url(pem.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, ""));
  const certBuffer = der.buffer.slice(der.byteOffset, der.byteOffset + der.byteLength);
  const x509 = await crypto.subtle.importKey("spki", await extractSpki(certBuffer), { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]);
  const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", x509, b64url(parts[2]), new TextEncoder().encode(parts[0] + "." + parts[1]));
  if (!valid) throw new Error("Sign-in token signature is invalid.");
  return claims.sub;
}

// Extract SubjectPublicKeyInfo from the TBSCertificate sequence.
async function extractSpki(buffer) {
  const bytes = new Uint8Array(buffer);
  let i = 0;
  const readTlv = () => {
    const start = i;
    const tag = bytes[i++];
    let length = bytes[i++];
    if (length & 0x80) {
      const count = length & 0x7f;
      if (!count || count > 4) throw new Error("Bad certificate length.");
      length = 0;
      for (let n = 0; n < count; n++) length = length * 256 + bytes[i++];
    }
    const valueStart = i;
    const end = valueStart + length;
    if (end > bytes.length) throw new Error("Truncated certificate.");
    i = end;
    return { tag, start, valueStart, end };
  };
  const cert = readTlv();
  if (cert.tag !== 0x30) throw new Error("Bad certificate.");
  i = cert.valueStart;
  const tbs = readTlv();
  if (tbs.tag !== 0x30) throw new Error("Bad certificate body.");
  const tbsEnd = tbs.end;
  i = tbs.valueStart;
  if (bytes[i] === 0xa0) readTlv(); // optional version
  readTlv(); // serial number
  readTlv(); // signature algorithm
  readTlv(); // issuer
  readTlv(); // validity
  readTlv(); // subject
  const spki = readTlv();
  if (spki.tag !== 0x30 || spki.end > tbsEnd) throw new Error("Certificate public key missing.");
  return bytes.slice(spki.start, spki.end).buffer;
}

function base64UrlBytes(bytes) { let binary=""; for (const b of new Uint8Array(bytes)) binary+=String.fromCharCode(b); return btoa(binary).replace(/\+/g,"-").replace(/\//g,"_").replace(/=+$/g,""); }
function base64UrlText(value) { return base64UrlBytes(new TextEncoder().encode(value)); }
let fcmAccessCache={token:"",expires:0};
async function firebaseMessagingAccessToken(env) {
  if (fcmAccessCache.token && fcmAccessCache.expires>Date.now()+60000) return fcmAccessCache.token;
  const email=env.FIREBASE_CLIENT_EMAIL, pem=String(env.FIREBASE_PRIVATE_KEY||"").replace(/\\n/g,"\n");
  if (!email || !pem || !env.FIREBASE_PROJECT_ID) throw new Error("Firebase messaging credentials are missing.");
  const der=atob(pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g,""));
  const keyBytes=Uint8Array.from(der,c=>c.charCodeAt(0));
  const key=await crypto.subtle.importKey("pkcs8",keyBytes.buffer,{name:"RSASSA-PKCS1-v1_5",hash:"SHA-256"},false,["sign"]);
  const issued=now();
  const unsigned=base64UrlText(JSON.stringify({alg:"RS256",typ:"JWT"}))+"."+base64UrlText(JSON.stringify({iss:email,scope:"https://www.googleapis.com/auth/firebase.messaging",aud:"https://oauth2.googleapis.com/token",iat:issued,exp:issued+3600}));
  const signature=await crypto.subtle.sign("RSASSA-PKCS1-v1_5",key,new TextEncoder().encode(unsigned));
  const assertion=unsigned+"."+base64UrlBytes(signature);
  const response=await fetch("https://oauth2.googleapis.com/token",{method:"POST",headers:{"content-type":"application/x-www-form-urlencoded"},body:new URLSearchParams({grant_type:"urn:ietf:params:oauth:grant-type:jwt-bearer",assertion})});
  const data=await response.json(); if(!response.ok||!data.access_token) throw new Error(data.error_description||"Firebase OAuth token request failed.");
  fcmAccessCache={token:data.access_token,expires:Date.now()+Number(data.expires_in||3600)*1000}; return data.access_token;
}
async function sendCustomerPush(env,shopId,customerUid,orderId,status,origin) {
  if(!customerUid) {
    console.warn("Push diagnostic: order has no customer UID",{orderId,status});
    return;
  }
  try {
    const rows=await env.DB.prepare("SELECT token FROM sd_customer_push_tokens WHERE shop_id=? AND customer_uid=?").bind(shopId,customerUid).all();
    const tokens=(rows.results||[]).map(x=>x.token).filter(Boolean);
    console.log("Push diagnostic: customer token lookup",{orderId,status,tokenCount:tokens.length});
    if(!tokens.length) return;
    const access=await firebaseMessagingAccessToken(env);
    for(const token of tokens) {
      const response=await fetch("https://fcm.googleapis.com/v1/projects/"+encodeURIComponent(env.FIREBASE_PROJECT_ID)+"/messages:send",{method:"POST",headers:{authorization:"Bearer "+access,"content-type":"application/json"},body:JSON.stringify({message:{token,notification:{title:"Smart Dukaan order update",body:"Your order "+orderId+" is now "+String(status).toUpperCase()+"."},webpush:{fcm_options:{link:origin+"/shop/"+encodeURIComponent(shopId)+"?order="+encodeURIComponent(orderId)}}}})});
      const detail=await response.text();
      if(response.ok) {
        console.log("FCM accepted push message",{orderId,status,httpStatus:response.status,response:detail.slice(0,200)});
      } else {
        console.error("FCM rejected push message",{orderId,status,httpStatus:response.status,detail:detail.slice(0,300)});
        if(response.status===404||/UNREGISTERED|registration-token-not-registered/i.test(detail)) {
          await env.DB.prepare("DELETE FROM sd_customer_push_tokens WHERE shop_id=? AND customer_uid=? AND token=?").bind(shopId,customerUid,token).run();
          console.warn("Push diagnostic: removed unregistered token",{orderId});
        }
      }
    }
  } catch(error) {
    console.error("Customer push notification failed",{orderId,status,error:error?.message||String(error)});
  }
}

function cors(request) {
  const origin = request.headers.get("origin");
  const headers = new Headers({ "access-control-allow-methods": "GET,POST,PATCH,OPTIONS", "access-control-allow-headers": "content-type,authorization", "vary": "Origin" });
  if (origin && /^https:\/\/[a-z0-9.-]+(?::\d+)?$/i.test(origin)) headers.set("access-control-allow-origin", origin);
  return headers;
}
function withCors(response, request) {
  const headers = new Headers(response.headers);
  for (const [k,v] of cors(request)) headers.set(k,v);
  return new Response(response.body, { status: response.status, headers });
}
async function body(request, max = 256000) {
  const text = await request.text();
  if (text.length > max) throw new Error("Request is too large.");
  return JSON.parse(text || "{}");
}
async function owner(request, env) { return verifyFirebaseToken(request, env); }

async function catalog(env, shopId) {
  const shop = await env.DB.prepare("SELECT shop_id, shop_name FROM sd_shops WHERE shop_id=? AND is_published=1").bind(shopId).first();
  if (!shop) return null;
  const products = await env.DB.prepare("SELECT product_id, name, category, selling_price, stock FROM sd_products WHERE shop_id=? AND is_available=1 AND stock>0 ORDER BY name").bind(shopId).all();
  return { shop: { id: shop.shop_id, name: shop.shop_name }, products: products.results || [] };
}

async function handle(request, env) {
  if (!env.DB) return json({ error: "D1 binding DB is missing." }, 503);
  const url = new URL(request.url);
  const path = url.pathname.split("/").filter(Boolean);
  if (request.method === "GET" && url.pathname === "/health") return json({ ok: true, service: "Smart Dukaan Orders API" });

  if (request.method === "POST" && url.pathname === "/api/owner/catalog") {
    const uid = await owner(request, env);
    const data = await body(request);
    const shopName = String(data.shopName || "Smart Dukaan Shop").trim().slice(0, 80) || "Smart Dukaan Shop";
    if (!Array.isArray(data.products) || data.products.length > 1000) return json({ error: "Invalid product list." }, 400);
    const stamp = now();
    const statements = [
      env.DB.prepare("INSERT INTO sd_shops(shop_id,shop_name,is_published,updated_at) VALUES(?,?,1,?) ON CONFLICT(shop_id) DO UPDATE SET shop_name=excluded.shop_name, updated_at=excluded.updated_at").bind(uid, shopName, stamp),
      // Mark the previous catalog unavailable first; products in this publish are re-enabled below.
      env.DB.prepare("UPDATE sd_products SET is_available=0,updated_at=? WHERE shop_id=?").bind(stamp, uid)
    ];
    const seen = new Set();
    for (const p of data.products) {
      const id = String(p.id || "").slice(0, 100);
      const name = String(p.name || "").trim().slice(0, 120);
      const price = Number(p.sellingPrice);
      const stock = Math.max(0, Math.floor(Number(p.stock) || 0));
      if (!id || !name || seen.has(id) || !Number.isFinite(price) || price < 0 || price > 10000000) continue;
      seen.add(id);
      statements.push(env.DB.prepare("INSERT INTO sd_products(shop_id,product_id,name,category,selling_price,stock,is_available,updated_at) VALUES(?,?,?,?,?,?,1,?) ON CONFLICT(shop_id,product_id) DO UPDATE SET name=excluded.name,category=excluded.category,selling_price=excluded.selling_price,stock=excluded.stock,is_available=1,updated_at=excluded.updated_at").bind(uid,id,name,String(p.category || "").slice(0,80),price,stock,stamp));
    }
    await env.DB.batch(statements);
    return json({ ok: true, published: seen.size, shopId: uid, shopUrl: new URL("/shop/" + encodeURIComponent(uid), url.origin).toString() });
  }

  if (request.method === "GET" && path[0] === "api" && path[1] === "shop" && path[2] && path.length === 3) {
    const data = await catalog(env, path[2]);
    return data ? json(data) : json({ error: "Shop not found or not published." }, 404);
  }

  if (request.method === "POST" && path[0] === "api" && path[1] === "shop" && path[2] && path[3] === "push-token" && path.length === 4) {
    const uid=await verifyFirebaseToken(request,env); const data=await body(request,8000); const token=String(data.token||"").trim();
    if(token.length<40||token.length>4096) return json({error:"Invalid notification token."},400);
    const stamp=now(); await env.DB.prepare("INSERT INTO sd_customer_push_tokens(shop_id,customer_uid,token,created_at,updated_at) VALUES(?,?,?,?,?) ON CONFLICT(shop_id,customer_uid,token) DO UPDATE SET updated_at=excluded.updated_at").bind(path[2],uid,token,stamp,stamp).run();
    return json({ok:true});
  }

  if ((request.method === "GET" || request.method === "PUT") && path[0] === "api" && path[1] === "shop" && path[2] && path[3] === "profile" && path.length === 4) {
    const uid = await verifyFirebaseToken(request, env);
    if (request.method === "GET") {
      const profile = await env.DB.prepare("SELECT customer_name,customer_phone FROM sd_customer_profiles WHERE customer_uid=?").bind(uid).first();
      return json({ profile: profile ? { name: profile.customer_name, phone: profile.customer_phone } : null });
    }
    const data = await body(request, 4000);
    const name = String(data.name || "").trim().slice(0, 80);
    const phone = String(data.phone || "").replace(/[^0-9+]/g, "").slice(0, 16);
    if (name.length < 2 || phone.replace(/\D/g, "").length < 10) return json({ error: "Enter your name and a valid mobile number." }, 400);
    await env.DB.prepare("INSERT INTO sd_customer_profiles(customer_uid,customer_name,customer_phone,updated_at) VALUES(?,?,?,?) ON CONFLICT(customer_uid) DO UPDATE SET customer_name=excluded.customer_name,customer_phone=excluded.customer_phone,updated_at=excluded.updated_at").bind(uid,name,phone,now()).run();
    return json({ ok: true, profile: { name, phone } });
  }
  if (request.method === "GET" && path[0] === "api" && path[1] === "shop" && path[2] && path[3] === "orders" && path.length === 4 && url.searchParams.get("mine") === "1") {
    const uid = await verifyFirebaseToken(request, env);
    const result = await env.DB.prepare("SELECT order_id,customer_name,customer_phone,items_json,total_amount,status,created_at,updated_at FROM sd_orders WHERE shop_id=? AND customer_uid=? ORDER BY created_at DESC LIMIT 50").bind(path[2],uid).all();
    return json({ orders:(result.results || []).map(o => ({ id:o.order_id, customerName:o.customer_name, customerPhone:o.customer_phone, items:JSON.parse(o.items_json), totalAmount:o.total_amount, status:o.status, createdAt:o.created_at, updatedAt:o.updated_at })) });
  }

  if (request.method === "GET" && path[0] === "api" && path[1] === "shop" && path[2] && path[3] === "orders" && path[4]) {
    const phone = String(url.searchParams.get("phone") || "").replace(/[^0-9+]/g, "").slice(0, 16);
    if (phone.replace(/\D/g, "").length < 10) return json({ error: "Enter the phone number used for this order." }, 400);
    const order = await env.DB.prepare("SELECT status,total_amount,items_json,updated_at FROM sd_orders WHERE order_id=? AND shop_id=? AND customer_phone=?").bind(path[4],path[2],phone).first();
    if (!order) return json({ error: "Order not found. Check the Order ID and phone number." }, 404);
    return json({ ok:true, status:order.status, totalAmount:order.total_amount, items:JSON.parse(order.items_json), updatedAt:order.updated_at });
  }

  if (request.method === "POST" && path[0] === "api" && path[1] === "shop" && path[2] && path[3] === "orders") {
    const shopId = path[2];
    const data = await body(request, 20000);
    let customerUid = null;
    if (request.headers.get("authorization")) customerUid = await verifyFirebaseToken(request, env);
    const name = String(data.customerName || "").trim().slice(0, 80);
    const phone = String(data.customerPhone || "").replace(/[^0-9+]/g, "").slice(0, 16);
    if (name.length < 2 || phone.replace(/\D/g, "").length < 10 || !Array.isArray(data.items) || !data.items.length || data.items.length > 50) return json({ error: "Enter a valid name, mobile number and cart." }, 400);
    const current = await catalog(env, shopId);
    if (!current) return json({ error: "Shop is unavailable." }, 404);
    const available = new Map(current.products.map(p => [p.product_id, p]));
    // Merge repeated cart rows so combined quantity is checked against available stock.
    const requested = new Map();
    for (const item of data.items) {
      const id = String(item.productId || "");
      const qty = Number(item.quantity);
      if (!Number.isInteger(qty) || qty < 1 || qty > 99) return json({ error: "Invalid product quantity." }, 400);
      requested.set(id, (requested.get(id) || 0) + qty);
    }
    const items = []; let total = 0;
    for (const [id, qty] of requested) {
      const p = available.get(id);
      if (!p || qty > 99 || p.stock < qty) return json({ error: "A product is unavailable or has insufficient stock. Refresh the shop and try again." }, 409);
      items.push({ productId: p.product_id, productName: p.name, quantity: qty, unitPrice: p.selling_price });
      total += p.selling_price * qty;
    }
    const orderId = crypto.randomUUID();
    const stamp = now();
    await env.DB.batch([
      env.DB.prepare("INSERT INTO sd_orders(order_id,shop_id,customer_name,customer_phone,customer_uid,items_json,total_amount,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,'pending',?,?)").bind(orderId,shopId,name,phone,customerUid,JSON.stringify(items),Number(total.toFixed(2)),stamp,stamp),
      ...items.map(i => env.DB.prepare("INSERT INTO sd_order_items(order_id,shop_id,product_id,product_name,quantity,unit_price) VALUES(?,?,?,?,?,?)").bind(orderId,shopId,i.productId,i.productName,i.quantity,i.unitPrice))
    ]);
    return json({ ok: true, orderId, status: "pending", totalAmount: Number(total.toFixed(2)), payment: "Pay at shop: Cash or UPI" }, 201);
  }

  if (request.method === "GET" && url.pathname === "/api/owner/orders") {
    const uid = await owner(request, env);
    const result = await env.DB.prepare("SELECT order_id,customer_name,customer_phone,items_json,total_amount,status,created_at,updated_at FROM sd_orders WHERE shop_id=? ORDER BY created_at DESC LIMIT 100").bind(uid).all();
    return json({ orders: (result.results || []).map(o => ({ id:o.order_id, customerName:o.customer_name, customerPhone:o.customer_phone, items:JSON.parse(o.items_json), totalAmount:o.total_amount, status:o.status, createdAt:o.created_at, updatedAt:o.updated_at })) });
  }

  if (request.method === "PATCH" && path[0] === "api" && path[1] === "owner" && path[2] === "orders" && path[3]) {
    const uid = await owner(request, env);
    const data = await body(request, 4000);
    const next = String(data.status || "");
    if (!["accepted","rejected","ready","collected"].includes(next)) return json({ error: "Invalid order status." }, 400);
    const order = await env.DB.prepare("SELECT order_id,status,items_json,customer_uid FROM sd_orders WHERE order_id=? AND shop_id=?").bind(path[3],uid).first();
    if (!order) return json({ error: "Order not found." }, 404);
    const allowed = { pending:["accepted","rejected"], accepted:["ready"], ready:["collected"] };
    if (!(allowed[order.status] || []).includes(next)) return json({ error: "This status change is not allowed." }, 409);
    if (next === "accepted") {
      const items = JSON.parse(order.items_json);
      const token = crypto.randomUUID();
      const stamp = now();
      const claim = env.DB.prepare("UPDATE sd_orders SET status='accepted',stock_deduction_token=?,updated_at=? WHERE order_id=? AND shop_id=? AND status='pending' AND stock_deduction_token IS NULL AND NOT EXISTS (SELECT 1 FROM sd_order_items oi LEFT JOIN sd_products p ON p.shop_id=oi.shop_id AND p.product_id=oi.product_id WHERE oi.order_id=? AND (p.product_id IS NULL OR p.is_available<>1 OR p.stock<oi.quantity))").bind(token,stamp,path[3],uid,path[3]);
      const deductions = items.map(i => env.DB.prepare("UPDATE sd_products SET stock=stock-?,updated_at=? WHERE shop_id=? AND product_id=? AND stock>=? AND EXISTS(SELECT 1 FROM sd_orders WHERE order_id=? AND status='accepted' AND stock_deduction_token=?)").bind(i.quantity,stamp,uid,i.productId,i.quantity,path[3],token));
      await env.DB.batch([claim,...deductions]);
      const updated = await env.DB.prepare("SELECT status,stock_deduction_token FROM sd_orders WHERE order_id=? AND shop_id=?").bind(path[3],uid).first();
      if (updated?.status !== "accepted" || updated?.stock_deduction_token !== token) return json({ error: "Order was already processed or stock is insufficient." }, 409);
      const stockRows = await env.DB.prepare("SELECT product_id,stock FROM sd_products WHERE shop_id=? AND product_id IN (SELECT product_id FROM sd_order_items WHERE order_id=?)").bind(uid,path[3]).all();
      await sendCustomerPush(env,uid,order.customer_uid,path[3],"accepted",url.origin);
      return json({ ok:true, status:"accepted", message:"Order accepted. Stock deducted.", stocks:(stockRows.results || []).map(p => ({ productId:p.product_id, stock:p.stock })) });
    }
    const changed = await env.DB.prepare("UPDATE sd_orders SET status=?,updated_at=? WHERE order_id=? AND shop_id=? AND status=?").bind(next,now(),path[3],uid,order.status).run();
    if (!changed.meta?.changes) return json({ error:"Order was updated by another request." },409);
    await sendCustomerPush(env,uid,order.customer_uid,path[3],next,url.origin);
    return json({ ok:true,status:next });
  }

  if (request.method === "GET" && url.pathname === "/firebase-messaging-sw.js") {
    const script="self.addEventListener('push',event=>{let data={};try{data=event.data?event.data.json():{};}catch(e){data={body:event.data?event.data.text():''};}const n=data.notification||data;const title=n.title||'Smart Dukaan order update';const options={body:n.body||'Your order has a new update.',icon:'/icon-192.png',data:{url:(data.fcmOptions&&data.fcmOptions.link)||(data.webpush&&data.webpush.fcm_options&&data.webpush.fcm_options.link)||'/'} };event.waitUntil(self.registration.showNotification(title,options));});self.addEventListener('notificationclick',event=>{event.notification.close();const target=event.notification.data&&event.notification.data.url||'/';event.waitUntil(clients.matchAll({type:'window',includeUncontrolled:true}).then(list=>{for(const client of list){if('focus' in client){client.navigate(target);return client.focus();}}return clients.openWindow(target);}));});";
    return new Response(script,{headers:{"content-type":"application/javascript; charset=utf-8","service-worker-allowed":"/","cache-control":"no-store"}});
  }
  if (request.method === "GET" && path[0] === "shop" && path[1]) {
    const data = await catalog(env, path[1]);
    if (!data) return new Response("Shop not found or not published.", {status:404,headers:{"content-type":"text/plain; charset=utf-8"}});
    return new Response(storefrontHtml(data, url.origin), { headers: { "content-type":"text/html; charset=utf-8", "cache-control":"no-store", "x-content-type-options":"nosniff", "content-security-policy":"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline' https://www.gstatic.com https://www.google.com; connect-src 'self' https://identitytoolkit.googleapis.com https://securetoken.googleapis.com https://www.googleapis.com https://www.google.com https://fcmregistrations.googleapis.com https://firebaseinstallations.googleapis.com; worker-src 'self'; manifest-src 'self'; frame-src https://www.google.com https://recaptcha.google.com https://www.recaptcha.net; base-uri 'none'; form-action 'none'; frame-ancestors 'none'" } });
  }
  return json({ error: "Not found." }, 404);
}

function storefrontHtml(data, origin) {
  const safe = JSON.stringify(data).replace(/</g,"\\u003c");
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${escapeHtml(data.shop.name)} | Smart Dukaan</title><style>
  *{box-sizing:border-box}body{margin:0;background:#f4f6fb;color:#15243a;font:16px system-ui}header{background:#10243e;color:white;padding:22px 18px}header h1{margin:0;font-size:23px}header p{margin:5px 0 0;color:#c8d7ec}.wrap{max-width:760px;margin:auto;padding:16px}.products{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:12px}.card,.panel{background:white;border:1px solid #e4e9f1;border-radius:14px;padding:15px}.card h3{margin:0 0 5px;font-size:17px}.muted{color:#68778c;font-size:13px}.price{font-weight:750;font-size:18px;margin:9px 0}.btn{border:0;border-radius:9px;background:#246bce;color:white;padding:10px 14px;font-weight:650}.btn:disabled{opacity:.4}.qty{display:flex;align-items:center;gap:12px}.qty button{width:32px;height:32px;border:1px solid #d5deea;border-radius:8px;background:white}.panel{margin-top:16px}.panel input{width:100%;padding:12px;border:1px solid #ccd5e2;border-radius:9px;margin:6px 0 12px;font:inherit}.row{display:flex;justify-content:space-between;gap:12px;margin:9px 0}.total{font-size:20px;font-weight:800}.notice{padding:12px;background:#eaf2ff;border-radius:10px;margin-top:12px}.dashnav{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:9px;margin-top:12px}.empty{padding:30px;text-align:center;color:#68778c}
  </style><header><div class="wrap"><h1>${escapeHtml(data.shop.name)}</h1><p>Order online · Collect at the shop · Pay by Cash or UPI</p></div></header><main class="wrap"><h2>Available products</h2><div id="products" class="products"></div><section class="panel"><h2>Your pickup order</h2><div id="cart"></div><label>Your name<input id="name" maxlength="80" autocomplete="name" placeholder="Customer name"></label><label>Mobile number<input id="phone" maxlength="16" inputmode="tel" autocomplete="tel" placeholder="10-digit mobile number"></label><button id="place" class="btn" style="width:100%">Place pickup order</button><div class="muted" style="margin-top:10px">Payment is made at the shop when you collect your order.</div><div id="message" role="status"></div></section><section class="panel"><h2>Customer login</h2><p class="muted">Create an account or sign in with your email to view your order history. You can still place orders without signing in.</p><label>Email address<input id="loginEmail" type="email" maxlength="160" autocomplete="email" placeholder="you@example.com"></label><label>Password<input id="loginPassword" type="password" minlength="6" maxlength="128" autocomplete="current-password" placeholder="At least 6 characters"></label><button id="emailSignIn" class="btn" type="button" onclick="customerEmailSignIn()">Sign in</button> <button id="emailSignUp" class="btn" type="button" onclick="customerEmailSignUp()">Create account</button> <button id="passwordReset" class="btn" type="button" onclick="customerPasswordReset()">Forgot password?</button><div id="loginMessage" role="status"></div><div id="signedInArea" hidden><section class="panel"><h2>Customer Dashboard</h2><p id="signedInText" class="muted"></p><div class="dashnav"><button class="btn" type="button" onclick="el('profileName').scrollIntoView({behavior:'smooth'})">My Profile</button><button class="btn" type="button" onclick="loadMyOrders();el('myOrders').scrollIntoView({behavior:'smooth'})">My Orders</button><button class="btn" type="button" onclick="el('trackId').scrollIntoView({behavior:'smooth'})">Order Tracking</button><button class="btn" type="button" onclick="el('signedInText').scrollIntoView({behavior:'smooth'})">Account Details</button><button class="btn" type="button" onclick="customerLogout()">Logout</button></div></section><h3>My Profile</h3><label>Your name<input id="profileName" maxlength="80" autocomplete="name" placeholder="Your name"></label><label>Mobile number<input id="profilePhone" maxlength="16" inputmode="tel" autocomplete="tel" placeholder="10-digit mobile number"></label><button class="btn" type="button" onclick="saveCustomerProfile()">Save profile</button><div id="profileMessage" role="status"></div><button class="btn" type="button" onclick="loadMyOrders()">My orders</button> <button class="btn" type="button" onclick="customerLogout()">Sign out</button><h3>Order Notifications</h3><p class="muted">Enable notifications to get order updates even when this shop page is closed.</p><button class="btn" type="button" onclick="enableOrderPush()">Enable order notifications</button><p id="pushMessage" class="muted" role="status"></p><div id="customerNotifications" aria-live="polite"><p class="muted">Sign in to receive order updates.</p></div><div id="myOrders" aria-live="polite"></div></div></section><section class="panel"><h2>Track your order</h2><label>Order ID<input id="trackId" maxlength="36" placeholder="Paste your order ID"></label><label>Mobile number<input id="trackPhone" maxlength="16" inputmode="tel" placeholder="Same phone number used at checkout"></label><button id="trackButton" class="btn" type="button" onclick="trackOrder()">Track order</button><div id="trackMessage" role="status"></div></section></main><script src="https://www.gstatic.com/firebasejs/10.14.1/firebase-app-compat.js"></script><script src="https://www.gstatic.com/firebasejs/10.14.1/firebase-auth-compat.js"></script><script src="https://www.gstatic.com/firebasejs/10.14.1/firebase-messaging-compat.js"></script><script>
  const firebaseConfig={apiKey:"AIzaSyC2aUl3n2zvv1ADN3w4PucrO20DFcVrjjM",authDomain:"smart-dukaan-406c7.firebaseapp.com",projectId:"smart-dukaan-406c7",messagingSenderId:"811599526084",appId:"1:811599526084:web:4592783ec64ab8bc187191"};
  firebase.initializeApp(firebaseConfig);const customerAuth=firebase.auth();
  async function enableOrderPush(){
    const status=el('pushMessage'); const user=customerAuth.currentUser;
    if(!user){status.textContent='Please sign in first.';return;}
    if(!('serviceWorker' in navigator)||!('Notification' in window)||!('PushManager' in window)){status.textContent='This browser does not support web push notifications.';return;}
    if(!window.isSecureContext){status.textContent='Notifications require a secure HTTPS connection.';return;}
    if(!(await firebase.messaging.isSupported())){status.textContent='Push notifications are not supported in this browser.';return;}
    try{
      status.textContent='Requesting notification permission…'; const permission=await Notification.requestPermission();
      if(permission!=='granted'){status.textContent='Notifications were not allowed. You can enable them in browser settings.';return;}
      status.textContent='Setting up notifications…'; const registration=await navigator.serviceWorker.register('/firebase-messaging-sw.js');
      const messaging=firebase.messaging(); const token=await messaging.getToken({vapidKey:'BHiWSoocACLQzukg1FJUyZG5LIRqwYMG3g4sixa26LyafKriZyLfSmq6w89wbwbRcLAhEFXmEgTyt-TO2kkADBg',serviceWorkerRegistration:registration});
      if(!token)throw new Error('Could not create a notification token.');
      const idToken=await user.getIdToken(); const response=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/push-token',{method:'POST',headers:{'content-type':'application/json',authorization:'Bearer '+idToken},body:JSON.stringify({token})});
      const result=await response.json(); if(!response.ok)throw new Error(result.error||'Could not save notification settings.');
      status.textContent='Order notifications enabled on this device.';
    }catch(error){status.textContent=error.message||'Could not enable notifications. Please try again.';}
  }
  async function customerEmailSignIn(){const email=el('loginEmail').value.trim(),password=el('loginPassword').value;if(!email||password.length<6){el('loginMessage').textContent='Enter a valid email and password (at least 6 characters).';return;}el('emailSignIn').disabled=true;el('loginMessage').textContent='Signing in…';try{await customerAuth.signInWithEmailAndPassword(email,password);el('loginMessage').textContent='Signed in successfully.';}catch(e){el('loginMessage').textContent=e.message||'Could not sign in.';}finally{el('emailSignIn').disabled=false;}}
  async function customerEmailSignUp(){const email=el('loginEmail').value.trim(),password=el('loginPassword').value;if(!email||password.length<6){el('loginMessage').textContent='Enter a valid email and password (at least 6 characters).';return;}el('emailSignUp').disabled=true;el('loginMessage').textContent='Creating your account…';try{await customerAuth.createUserWithEmailAndPassword(email,password);el('loginMessage').textContent='Account created and signed in successfully.';}catch(e){el('loginMessage').textContent=e.message||'Could not create account.';}finally{el('emailSignUp').disabled=false;}}
  async function customerPasswordReset(){const email=el('loginEmail').value.trim();if(!email){el('loginMessage').textContent='Enter your email address first.';el('loginEmail').focus();return;}el('passwordReset').disabled=true;el('loginMessage').textContent='Sending password reset email…';try{await customerAuth.sendPasswordResetEmail(email);el('loginMessage').textContent='Password reset email sent. Check your inbox and spam folder.';}catch(e){el('loginMessage').textContent=e.message||'Could not send password reset email.';}finally{el('passwordReset').disabled=false;}}
  async function customerProfileRequest(method,payload){const user=customerAuth.currentUser;if(!user)throw new Error('Please sign in first.');const token=await user.getIdToken();const r=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/profile',{method,headers:{authorization:'Bearer '+token,...(payload?{'content-type':'application/json'}:{})},body:payload?JSON.stringify(payload):undefined});const d=await r.json();if(!r.ok)throw new Error(d.error||'Profile request failed.');return d;}
  async function loadCustomerProfile(){try{const d=await customerProfileRequest('GET');if(d.profile){el('profileName').value=d.profile.name||'';el('profilePhone').value=d.profile.phone||'';el('name').value=d.profile.name||el('name').value;el('phone').value=d.profile.phone||el('phone').value;}}catch(e){el('profileMessage').textContent=e.message;}}
  async function saveCustomerProfile(){const name=el('profileName').value.trim(),phone=el('profilePhone').value.trim();el('profileMessage').textContent='Saving profile…';try{const d=await customerProfileRequest('PUT',{name,phone});el('name').value=d.profile.name;el('phone').value=d.profile.phone;el('profileMessage').textContent='Profile saved successfully.';}catch(e){el('profileMessage').textContent=e.message;}}
  async function customerLogout(){await customerAuth.signOut();el('loginMessage').textContent='Signed out.';}
  const knownOrderStatuses={};let notificationTimer=null;
  async function loadCustomerNotifications(silent=false){const user=customerAuth.currentUser;if(!user)return;try{const token=await user.getIdToken();const r=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/orders?mine=1',{headers:{authorization:'Bearer '+token}});const d=await r.json();if(!r.ok)throw new Error(d.error||'Could not check notifications.');const orders=d.orders||[];const changes=[];orders.forEach(o=>{const status=String(o.status||'pending').toLowerCase();if(Object.prototype.hasOwnProperty.call(knownOrderStatuses,o.id)&&knownOrderStatuses[o.id]!==status){changes.push('Order '+o.id+' is now '+status.toUpperCase()+'.');}knownOrderStatuses[o.id]=status;});if(changes.length){el('customerNotifications').innerHTML=changes.map(x=>'<div class="notice"><b>Order update</b><br>'+esc(x)+'</div>').join('')+el('customerNotifications').innerHTML;}else if(!el('customerNotifications').textContent.trim()||el('customerNotifications').textContent.includes('Sign in to receive')||el('customerNotifications').textContent.includes('Checking order updates')){el('customerNotifications').innerHTML=orders.length?orders.map(o=>'<div class="notice">Order '+esc(o.id)+': <b>'+esc(String(o.status||'pending').toUpperCase())+'</b></div>').join(''):'<p class="muted">No order updates yet.</p>';} }catch(e){if(!silent)el('customerNotifications').textContent=e.message;}}
  async function loadMyOrders(){const user=customerAuth.currentUser;if(!user){el('loginMessage').textContent='Please sign in first.';return;}el('myOrders').textContent='Loading your orders…';try{const token=await user.getIdToken();const r=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/orders?mine=1',{headers:{authorization:'Bearer '+token}});const d=await r.json();if(!r.ok)throw new Error(d.error||'Could not load orders.');el('myOrders').innerHTML=(d.orders||[]).length?d.orders.map(o=>'<div class="notice" style="margin-top:10px"><b>Order: '+esc(o.id)+'</b><br>Status: '+esc(String(o.status||'').toUpperCase())+'<br>Total: '+money(o.totalAmount)+'<br>'+o.items.map(i=>esc(i.productName)+' × '+i.quantity).join(', ')+'</div>').join(''):'<p class="muted">No orders found for this account yet.</p>';}catch(e){el('myOrders').textContent=e.message;}}
  customerAuth.onAuthStateChanged(user=>{el('signedInArea').hidden=!user;if(notificationTimer){clearInterval(notificationTimer);notificationTimer=null;}if(user){el('signedInText').textContent='Signed in: '+(user.email||'Customer');el('loginMessage').textContent='You are signed in.';loadCustomerProfile();Object.keys(knownOrderStatuses).forEach(k=>delete knownOrderStatuses[k]);el('customerNotifications').innerHTML='<p class="muted">Checking order updates…</p>';loadCustomerNotifications();notificationTimer=setInterval(()=>loadCustomerNotifications(true),30000);}else{el('myOrders').innerHTML='';el('customerNotifications').innerHTML='<p class="muted">Sign in to receive order updates.</p>';Object.keys(knownOrderStatuses).forEach(k=>delete knownOrderStatuses[k]);el('profileMessage').textContent='';}});
  const DATA=${safe};const cart={};const money=n=>'₹'+Number(n).toFixed(2);const el=id=>document.getElementById(id);
  function render(){el('products').innerHTML=DATA.products.length?DATA.products.map(p=>'<article class="card"><h3>'+esc(p.name)+'</h3><div class="muted">'+esc(p.category||'')+'</div><div class="price">'+money(p.selling_price)+'</div><div class="row"><span class="muted">'+p.stock+' available</span><button class="btn" onclick="add(\\''+escAttr(p.product_id)+'\\')">Add</button></div></article>').join(''):'<div class="empty">No products available right now.</div>';const rows=DATA.products.filter(p=>cart[p.product_id]).map(p=>'<div class="row"><span>'+esc(p.name)+' × '+cart[p.product_id]+'</span><span><b>'+money(p.selling_price*cart[p.product_id])+'</b> <button class="qtybtn" onclick="removeOne(\\''+escAttr(p.product_id)+'\\')">−</button></span></div>').join('');const total=DATA.products.reduce((s,p)=>s+(cart[p.product_id]||0)*p.selling_price,0);el('cart').innerHTML=rows?(rows+'<div class="row total"><span>Total</span><span>'+money(total)+'</span></div>'):'<p class="muted">Your cart is empty.</p>';el('place').disabled=!total;}
  function add(id){const p=DATA.products.find(x=>x.product_id===id);if(p&&(cart[id]||0)<Math.min(99,p.stock))cart[id]=(cart[id]||0)+1;render();}function removeOne(id){if(cart[id]){cart[id]--;if(!cart[id])delete cart[id];}render();}
  function esc(s){return String(s).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));}function escAttr(s){return String(s).replace(/[^a-zA-Z0-9_-]/g,'');}
  async function trackOrder(){const id=el('trackId').value.trim(),phone=el('trackPhone').value.trim();if(!id||phone.replace(/\D/g,'').length<10){el('trackMessage').textContent='Enter your Order ID and valid phone number.';return;}el('trackButton').disabled=true;el('trackMessage').textContent='Checking order…';try{const r=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/orders/'+encodeURIComponent(id)+'?phone='+encodeURIComponent(phone));const d=await r.json();if(!r.ok)throw new Error(d.error||'Could not find order.');const names=(d.items||[]).map(i=>esc(i.productName)+' × '+i.quantity).join(', ');el('trackMessage').innerHTML='<div class="notice"><b>Status: '+esc(String(d.status || 'Unknown').toUpperCase())+'</b><br>'+names+'<br>Total: '+money(d.totalAmount)+'</div>';}catch(e){el('trackMessage').textContent=e.message;}finally{el('trackButton').disabled=false;}}
  el('place').onclick=async()=>{const customerName=el('name').value.trim(),customerPhone=el('phone').value.trim(),items=Object.entries(cart).map(([productId,quantity])=>({productId,quantity}));if(customerName.length<2||customerPhone.replace(/\D/g,'').length<10||!items.length){el('message').textContent='Enter your name, valid mobile number and add products.';return;}el('place').disabled=true;el('message').textContent='Placing your order…';try{const orderHeaders={'content-type':'application/json'};if(customerAuth.currentUser)orderHeaders.authorization='Bearer '+await customerAuth.currentUser.getIdToken();const r=await fetch('/api/shop/'+encodeURIComponent(DATA.shop.id)+'/orders',{method:'POST',headers:orderHeaders,body:JSON.stringify({customerName,customerPhone,items})});const d=await r.json();if(!r.ok)throw new Error(d.error||'Could not place order.');el('message').innerHTML='<div class="notice"><b>Order placed!</b><br>Order ID: '+esc(d.orderId)+'<br>Total: '+money(d.totalAmount)+'<br>Please collect at the shop and pay by Cash or UPI.</div>';el('trackId').value=d.orderId;el('trackPhone').value=customerPhone;Object.keys(cart).forEach(k=>delete cart[k]);render();trackOrder();}catch(e){el('message').textContent=e.message;}finally{el('place').disabled=false;}};
  render();
  </script></html>`;
}
function escapeHtml(s){return String(s).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") return new Response(null,{status:204,headers:cors(request)});
    try { return withCors(await handle(request,env),request); }
    catch (error) { return withCors(json({error:error?.message || "Request failed."},400),request); }
  }
};
