/* Recette automatisee de NYX Mobile V3.
   Sert les vrais fichiers statiques derriere une passerelle bouchonnee (chat / tts / tools /
   whoami) et pilote un Chromium au format Pixel. Verifie le rendu, l'absence de couleur,
   l'affichage progressif, les actions de message, le menu lateral, les pieces jointes,
   l'overlay vocal, l'animation de l'avatar et l'interruption.
   Usage: node tests/recette_v3.mjs [--headed] */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { createRequire } from "node:module";
const require_ = createRequire(import.meta.url);
const { chromium } = require_(process.env.NYX_PW || "/opt/node-tools/node_modules/playwright");

const ROOT = path.resolve(path.dirname(new URL(import.meta.url).pathname), "..");
const STATIC = path.join(ROOT, "static");
const OUT = process.env.NYX_OUT || "/tmp/nyx-recette";
fs.mkdirSync(OUT, { recursive: true });

/* ---------------- passerelle bouchonnee ---------------- */
const TYPES = { ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8",
  ".json": "application/manifest+json", ".svg": "image/svg+xml", ".png": "image/png" };
function wav(seconds = 0.9, freq = 180) {
  const sr = 8000, n = Math.floor(sr * seconds), b = Buffer.alloc(44 + n);
  b.write("RIFF", 0); b.writeUInt32LE(36 + n, 4); b.write("WAVEfmt ", 8);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22);
  b.writeUInt32LE(sr, 24); b.writeUInt32LE(sr, 28); b.writeUInt16LE(1, 32); b.writeUInt16LE(8, 34);
  b.write("data", 36); b.writeUInt32LE(n, 40);
  for (let i = 0; i < n; i++) b[44 + i] = 128 + Math.round(90 * Math.sin((2 * Math.PI * freq * i) / sr));
  return b;
}
const CALLS = { chat: 0, tts: 0, feedback: [], texts: [] };
const ANSWER = "Voici l'etat demande.\n\n- Horloge synchronisee sur le controleur de domaine.\n- Service AppVision actif depuis 4 jours.\n- Disque D a 68 pour cent.\n\n```powershell\nGet-Service AppVision | Select-Object Status, Name\n```\n\nLe deuxieme point merite une verification sur site. Je peux relancer le controle si tu veux.";
const TOOLS = JSON.parse(fs.readFileSync(path.join(ROOT, "tools.json"), "utf8")).tools;
const srv = http.createServer((req, res) => {
  const url = new URL(req.url, "http://127.0.0.1");
  const send = (code, body, type, extra = {}) => {
    res.writeHead(code, { "Content-Type": type, "Content-Length": body.length, "Cache-Control": "no-store", ...extra });
    res.end(body);
  };
  if (url.pathname.startsWith("/api/")) {
    if (req.method === "GET" && url.pathname === "/api/whoami")
      return send(200, Buffer.from(JSON.stringify({ login: "recette@bewolf", model: "Nyx-Qwen3.6-35B-A3B-Q5", version: "3.0.0", voices: ["vivienne", "denise"] })), "application/json");
    if (req.method === "GET" && url.pathname === "/api/tools")
      return send(200, Buffer.from(JSON.stringify({ tools: TOOLS })), "application/json");
    let body = "";
    req.on("data", c => body += c);
    return req.on("end", () => {
      const p = (() => { try { return JSON.parse(body); } catch { return {}; } })();
      if (url.pathname === "/api/chat") {
        CALLS.chat++;
        return setTimeout(() => send(200, Buffer.from(JSON.stringify({ id: "r" + CALLS.chat, content: ANSWER, latency_s: 1.4 })), "application/json"), 120);
      }
      if (url.pathname === "/api/tts") { CALLS.tts++; CALLS.texts.push(p.text || ""); return send(200, wav(), "audio/wav"); }
      if (url.pathname === "/api/feedback") { CALLS.feedback.push(p); return send(200, Buffer.from('{"ok":true}'), "application/json"); }
      return send(404, Buffer.from("{}"), "application/json");
    });
  }
  const map = { "/": "index.html", "/index.html": "index.html", "/manifest.json": "manifest.json",
    "/sw.js": "sw.js", "/icon.svg": "icon.svg", "/icon-192.png": "icon-192.png", "/icon-512.png": "icon-512.png" };
  const f = map[url.pathname];
  if (!f) return send(404, Buffer.from("{}"), "application/json");
  const data = fs.readFileSync(path.join(STATIC, f));
  send(200, data, TYPES[path.extname(f)] || "application/octet-stream", f === "sw.js" ? { "Service-Worker-Allowed": "/" } : {});
});
await new Promise(r => srv.listen(18799, "127.0.0.1", r));
const BASE = "http://127.0.0.1:18799";

/* ---------------- decodeur PNG minimal (verification monochrome) ---------------- */
function pngPixels(buf) {
  let o = 8, w = 0, h = 0, ct = 0, bd = 0, idat = [];
  while (o < buf.length) {
    const len = buf.readUInt32BE(o), type = buf.toString("ascii", o + 4, o + 8), d = buf.subarray(o + 8, o + 8 + len);
    if (type === "IHDR") { w = d.readUInt32BE(0); h = d.readUInt32BE(4); bd = d[8]; ct = d[9]; }
    else if (type === "IDAT") idat.push(d);
    else if (type === "IEND") break;
    o += 12 + len;
  }
  if (bd !== 8 || (ct !== 2 && ct !== 6)) throw new Error("PNG inattendu ct=" + ct + " bd=" + bd);
  const bpp = ct === 6 ? 4 : 3, raw = zlib.inflateSync(Buffer.concat(idat)), stride = w * bpp, out = Buffer.alloc(h * stride);
  let p = 0;
  for (let y = 0; y < h; y++) {
    const ft = raw[p++], line = raw.subarray(p, p + stride); p += stride;
    const cur = out.subarray(y * stride, (y + 1) * stride), prev = y ? out.subarray((y - 1) * stride, y * stride) : null;
    for (let i = 0; i < stride; i++) {
      const a = i >= bpp ? cur[i - bpp] : 0, b = prev ? prev[i] : 0, c = prev && i >= bpp ? prev[i - bpp] : 0, x = line[i];
      let v;
      if (ft === 0) v = x; else if (ft === 1) v = x + a; else if (ft === 2) v = x + b;
      else if (ft === 3) v = x + ((a + b) >> 1);
      else { const pa = Math.abs(b - c), pb = Math.abs(a - c), pc = Math.abs(a + b - 2 * c); v = x + (pa <= pb && pa <= pc ? a : pb <= pc ? b : c); }
      cur[i] = v & 255;
    }
  }
  return { w, h, bpp, data: out };
}
function colourAudit(buf, tol = 2) {
  const { w, h, bpp, data } = pngPixels(buf);
  let worst = 0, bad = 0, n = 0, sample = null;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = (y * w + x) * bpp, r = data[i], g = data[i + 1], b = data[i + 2];
    const d = Math.max(Math.abs(r - g), Math.abs(g - b), Math.abs(r - b));
    n++; if (d > worst) { worst = d; sample = [x, y, r, g, b]; }
    if (d > tol) bad++;
  }
  return { pixels: n, bad, worst, sample };
}

/* ---------------- harnais ---------------- */
const R = [];
const ok = (name, pass, info = "") => { R.push({ name, pass: !!pass, info }); console.log((pass ? "  OK   " : "  ECHEC") + "  " + name + (info ? "  — " + info : "")); };
const sleep = ms => new Promise(r => setTimeout(r, ms));

const browser = await chromium.launch({ headless: !process.argv.includes("--headed"),
  args: ["--autoplay-policy=no-user-gesture-required", "--no-sandbox", "--use-fake-ui-for-media-stream"] });
const ctx = await browser.newContext({ viewport: { width: 412, height: 915 }, deviceScaleFactor: 2,
  userAgent: "Mozilla/5.0 (Linux; Android 15; Pixel 10a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140 Mobile Safari/537.36",
  isMobile: true, hasTouch: true, locale: "fr-FR", permissions: ["clipboard-read", "clipboard-write"] });
const page = await ctx.newPage();
const errors = [];
page.on("pageerror", e => errors.push(String(e)));
page.on("console", m => { if (m.type() === "error" && !/favicon/i.test(m.text())) errors.push(m.text()); });

await page.goto(BASE + "/", { waitUntil: "load" });
await page.waitForFunction("window.NYX && window.NYX.BUILD");
await page.evaluate(() => { try { localStorage.clear(); } catch (e) {} });
await page.reload({ waitUntil: "load" });
await page.waitForFunction("window.NYX && window.NYX.BUILD");
await sleep(400);

ok("1. coquille chargee sans erreur JS", errors.length === 0, errors.slice(0, 2).join(" | "));
ok("2. identite et modele affiches", (await page.textContent("#status")).includes("Nyx-Qwen3.6"), await page.textContent("#status"));
ok("3. avatar present en entete, en accueil et dans l'overlay vocal",
  (await page.locator("#avMini svg.nyxav").count()) === 1 && (await page.locator(".empty .big svg.nyxav").count()) === 1 && (await page.locator("#avBig svg.nyxav").count()) === 1);
ok("4. pas de debordement horizontal", await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1),
  await page.evaluate(() => document.documentElement.scrollWidth + "px / " + window.innerWidth + "px"));

const shot1 = await page.screenshot();
fs.writeFileSync(path.join(OUT, "01-accueil.png"), shot1);
let a = colourAudit(shot1);
ok("5. accueil strictement monochrome", a.bad === 0, a.pixels + " pixels, ecart max " + a.worst);

/* --- envoi d'un message et affichage progressif --- */
await page.fill("#input", "Fais le point sur l'etat de sante de cette machine");
const lens = [];
await page.click("#sendBtn");
for (let i = 0; i < 26; i++) {
  lens.push(await page.evaluate(() => {
    const b = document.querySelectorAll(".msg.bot .bubble");
    return b.length ? b[b.length - 1].textContent.length : 0;
  }));
  await sleep(60);
}
await page.waitForFunction("document.querySelectorAll('.msg.bot .acts').length >= 1", null, { timeout: 15000 });
const grow = lens.filter((v, i) => i && v > lens[i - 1]).length;
ok("6. affichage progressif de la reponse", grow >= 4, grow + " paliers de longueur croissante observes");
ok("7. markdown final rendu (liste + bloc de code)",
  (await page.locator(".msg.bot ul li").count()) >= 3 && (await page.locator(".msg.bot pre code").count()) >= 1);
ok("8. boutons copie / regeneration / lecture / retours",
  (await page.locator(".msg.bot .acts .act").count()) === 5, (await page.locator(".msg.bot .acts .act").count()) + " actions");
ok("9. latence affichee", (await page.textContent(".msg.bot .lat")).includes("1.4"));

await page.locator(".msg.bot .acts .act").nth(0).click();
ok("10. copie dans le presse-papiers", (await page.evaluate(() => navigator.clipboard.readText())).includes("AppVision"));

await page.locator(".msg.bot .acts .act").nth(3).click();
await page.waitForFunction("window.__fb || true"); await sleep(500);
ok("11. retour positif transmis a la passerelle", CALLS.feedback.length === 1 && CALLS.feedback[0].rating === "up");

const beforeRegen = CALLS.chat;
await page.locator(".msg.bot .acts .act").nth(1).click();
await page.waitForFunction("document.querySelectorAll('.msg.bot .acts').length >= 1", null, { timeout: 15000 });
ok("12. regeneration relance un tour", CALLS.chat === beforeRegen + 1, "appels /api/chat = " + CALLS.chat);

/* --- menu lateral : historique, recherche, renommage, suppression, projets --- */
await page.click("#burger");
await sleep(320);
ok("13. menu lateral ouvert avec la discussion en cours", (await page.locator("#dlist .conv").count()) >= 1);
await page.fill("#q", "zzzintrouvable"); await sleep(120);
const none = await page.locator("#dlist .conv").count();
await page.fill("#q", "sante"); await sleep(120);
const found = await page.locator("#dlist .conv").count();
ok("14. recherche dans l'historique", none === 0 && found >= 1, "0 resultat pour un terme absent, " + found + " pour « sante »");
await page.fill("#q", "");
await page.locator("#dlist .conv .more").first().click(); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Renommer" }).first().click(); await sleep(200);
await page.fill("#modalBody input", "Recette V3");
await page.locator("#modalBody .btn.pri").click(); await sleep(250);
ok("15. renommage d'une discussion", (await page.locator("#dlist .conv button").first().textContent()) === "Recette V3");
await page.locator("#dlist .pj", { hasText: "Nouveau projet" }).click(); await sleep(200);
await page.fill("#modalBody input", "Lab BEWOLF");
await page.locator("#modalBody .btn.pri").click(); await sleep(250);
ok("16. creation d'un projet", (await page.locator("#dlist .pj", { hasText: "Lab BEWOLF" }).count()) === 1);
await page.locator("#dlist .conv .more").first().click(); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Deplacer" }).first().click(); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Lab BEWOLF" }).first().click(); await sleep(250);
ok("17. discussion rattachee au projet", await page.evaluate(() => { const p = window.NYX.S.projects[0]; return window.NYX.S.conversations.some(c => c.project === p.id); }));
const shot2 = await page.screenshot(); fs.writeFileSync(path.join(OUT, "02-menu.png"), shot2);
a = colourAudit(shot2); ok("18. menu lateral monochrome", a.bad === 0, "ecart max " + a.worst);
await page.locator("#scrim").click({ position: { x: 390, y: 600 } }); await sleep(300);

/* --- pieces jointes et outils --- */
await page.click("#plusBtn"); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Joindre" }).click();
const tmp = path.join(OUT, "journal.log");
fs.writeFileSync(tmp, "2026-12-01 06:10:02 AppVision service demarre\n2026-12-01 06:10:44 NTP ecart 0.2 s\n");
await page.setInputFiles("#file", tmp); await sleep(300);
ok("19. piece jointe texte acceptee", (await page.locator(".att b").textContent()) === "journal.log");
await page.click("#toolsBtn"); await sleep(300);
const nTools = await page.locator("#sheetBody .item").count();
ok("20. catalogue d'outils de l'agent accessible", nTools >= 20, nTools + " outils listes");
await page.locator("#sheetBody .item", { hasText: "lab_connectivity" }).click(); await sleep(200);
ok("21. un outil pre-remplit la demande", (await page.inputValue("#input")).includes("lab_connectivity"));
await page.evaluate(() => { document.querySelector("#input").value = ""; window.NYX.atts.length = 0; });
await page.evaluate(() => document.querySelector(".att button")?.click());

/* --- mode vocal : overlay, voix decoupee en phrases, avatar anime, interruption --- */
const ttsBefore = CALLS.tts;
await page.click("#voiceBtn"); await sleep(400);
ok("22. overlay vocal plein ecran ouvert", await page.evaluate(() => document.querySelector("#voice").classList.contains("on")));
ok("23. etat vocal explicite", ["Prete", "Je t'ecoute", "Micro coupe"].includes(await page.textContent("#vlabel")), await page.textContent("#vlabel"));
const LONG = "Premiere phrase de controle pour mesurer le temps avant le premier son. " +
  "Deuxieme phrase, volontairement plus longue, afin de verifier que le decoupage en segments tient la distance et reste lisible a l'oreille. " +
  "Troisieme phrase de controle. Quatrieme et derniere phrase de controle de la synthese vocale.";
const t0speak = Date.now();
await page.evaluate(t => { window.NYX.speakFull(t); }, LONG);
await page.waitForFunction("window.NYX.speaking === true", null, { timeout: 5000 });
const firstSound = Date.now() - t0speak;
const mouth = [], spoke = [];
for (let i = 0; i < 24; i++) {
  const st = await page.evaluate(() => ({ m: parseFloat(getComputedStyle(document.querySelector("#avBig")).getPropertyValue("--mouth")) || 0, s: window.NYX.speaking }));
  mouth.push(st.m); spoke.push(st.s); await sleep(70);
}
const chunks = CALLS.texts.slice(ttsBefore);
ok("24. voix decoupee en phrases, premier son demande tot", chunks.length >= 3 && chunks[0].length < 130 && chunks.every(c => c.length <= 260),
  chunks.length + " segments, premier de " + chunks[0].length + " caracteres, lecture demarree en " + firstSound + " ms");
ok("25. avatar anime pendant la parole", Math.max(...mouth) > 0.05 && new Set(mouth.map(v => v.toFixed(2))).size >= 3,
  "amplitude max " + Math.max(...mouth).toFixed(3) + ", " + new Set(mouth.map(v => v.toFixed(2))).size + " valeurs distinctes, parole active sur " + spoke.filter(Boolean).length + "/" + spoke.length + " releves");
const shot3 = await page.screenshot(); fs.writeFileSync(path.join(OUT, "03-vocal.png"), shot3);
a = colourAudit(shot3); ok("26. overlay vocal monochrome", a.bad === 0, "ecart max " + a.worst);
await page.click("#vstop"); await sleep(350);
ok("27. interruption immediate de la parole", await page.evaluate(() => !window.NYX.speaking && document.querySelector("#avBig").style.getPropertyValue("--mouth") === "0.000"));

const echo = await page.evaluate(() => {
  window.NYX.speakFull("Le service AppVision est actif depuis quatre jours.");
  return new Promise(r => setTimeout(() => r({
    echoDeSaPropreVoix: window.NYX.isEcho("le service appvision est actif"),
    paroleDeSigma: window.NYX.isEcho("attends stop change de sujet et parle moi du reseau"),
    tropCourt: window.NYX.isEcho("oui")
  }), 250));
});
await page.evaluate(() => window.NYX.stopSpeak());
ok("28. garde anti-echo : la voix de NYX n'est pas prise pour une question",
  echo.echoDeSaPropreVoix === true && echo.paroleDeSigma === false && echo.tropCourt === true, JSON.stringify(echo));
const split = await page.evaluate(() => window.NYX.splitSpeech("Un. Deux trois quatre. " + "cinq ".repeat(90) + ". Fin."));
ok("29. decoupage borne pour la synthese", split.every(s => s.length <= 260) && split.length >= 3, split.length + " segments, max " + Math.max(...split.map(s => s.length)) + " caracteres");
await page.click("#vclose"); await sleep(300);

/* --- suppression, persistance, service worker, manifeste --- */
await page.click("#burger"); await sleep(300);
const convBefore = await page.evaluate(() => window.NYX.S.conversations.length);
await page.locator("#dlist .conv .more").first().click(); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Supprimer" }).click(); await sleep(250);
await page.locator("#modalBody .btn.pri").click(); await sleep(350);
ok("30. suppression d'une discussion", await page.evaluate(() => window.NYX.S.conversations.length) < convBefore + 1 && (await page.evaluate(() => window.NYX.S.conversations.filter(c => c.msgs.length).length)) === 0);
await page.locator("#scrim").click({ position: { x: 390, y: 600 } }); await sleep(200);
await page.evaluate(() => window.NYX.submit("question de persistance"));
await page.waitForFunction("document.querySelectorAll('.msg.bot .acts').length >= 1", null, { timeout: 15000 });
await sleep(600);
await page.reload({ waitUntil: "load" });
await page.waitForFunction("window.NYX && window.NYX.BUILD");
await sleep(400);
ok("31. historique conserve apres rechargement", (await page.locator(".msg.user .bubble").count()) >= 1 && (await page.textContent(".msg.user .bubble")).includes("persistance"));
const sw = await page.evaluate(async () => { const r = await navigator.serviceWorker.getRegistration(); return { has: !!r, scope: r && r.scope, active: !!(r && r.active) }; });
ok("32. service worker enregistre et actif", sw.has && sw.active, JSON.stringify(sw));
const man = JSON.parse(fs.readFileSync(path.join(STATIC, "manifest.json"), "utf8"));
ok("33. manifeste plein ecran sans barre de navigation", man.display === "standalone" && man.theme_color === "#000000" && man.background_color === "#000000", man.display + " / " + man.theme_color);
ok("34. raccourci preserve (nom, start_url et scope inchanges)", man.name === "NYX — BEWOLF" && man.short_name === "NYX" && man.start_url === "/" && man.scope === "/", man.name + " " + man.start_url + man.scope);
const swTxt = fs.readFileSync(path.join(STATIC, "sw.js"), "utf8");
ok("35. cache PWA versionne et prise de main immediate", /nyx-shell-" \+ BUILD|nyx-shell-/.test(swTxt) && /skipWaiting/.test(swTxt) && /clients\.claim/.test(swTxt) && /3\.0\.0/.test(swTxt));

/* --- audit structurel de la palette --- */
const srcAudit = (() => {
  const s = fs.readFileSync(path.join(STATIC, "index.html"), "utf8") + fs.readFileSync(path.join(STATIC, "icon.svg"), "utf8");
  const bad = [];
  for (const h of new Set(s.match(/#[0-9a-fA-F]{3,8}\b/g) || [])) {
    const x = h.slice(1); let r, g, b;
    if (x.length === 3 || x.length === 4) [r, g, b] = [...x.slice(0, 3)].map(c => parseInt(c + c, 16));
    else [r, g, b] = [x.slice(0, 2), x.slice(2, 4), x.slice(4, 6)].map(v => parseInt(v, 16));
    if (!(r === g && g === b)) bad.push(h);
  }
  for (const m of s.match(/rgba?\([^)]*\)/g) || []) {
    const n = m.replace(/rgba?\(|\)/g, "").split(",").map(v => v.trim());
    if (n.length >= 3 && !(n[0] === n[1] && n[1] === n[2])) bad.push(m);
  }
  return bad;
})();
ok("36. aucune couleur dans les sources de l'interface", srcAudit.length === 0, srcAudit.join(" "));

/* --- mesure de fluidite du rendu --- */
const perf = await page.evaluate(async () => {
  const t = []; let last = performance.now();
  window.NYX.speakFull("Mesure de fluidite pendant l'animation de l'avatar et le rendu du fil.");
  await new Promise(res => { let n = 0; const f = now => { t.push(now - last); last = now; if (++n < 70) requestAnimationFrame(f); else res(); }; requestAnimationFrame(f); });
  window.NYX.stopSpeak();
  const s = t.slice(5).sort((a, b) => a - b);
  return { median: s[Math.floor(s.length / 2)], p95: s[Math.floor(s.length * 0.95)] };
});
ok("37. boucle d'animation fluide (sous 20 ms median)", perf.median < 20, "median " + perf.median.toFixed(1) + " ms, p95 " + perf.p95.toFixed(1) + " ms");
ok("38. aucune erreur JS sur l'ensemble de la recette", errors.length === 0, errors.slice(0, 3).join(" | "));

const shot4 = await page.screenshot({ fullPage: false });
fs.writeFileSync(path.join(OUT, "04-conversation.png"), shot4);
await page.locator("#avBig").screenshot({ path: path.join(OUT, "05-avatar.png") }).catch(() => {});

await browser.close();
srv.close();
const pass = R.filter(r => r.pass).length;
console.log("\n==== RECETTE NYX MOBILE V3 : " + pass + "/" + R.length + " controles reussis ====");
console.log("captures : " + OUT);
fs.writeFileSync(path.join(OUT, "resultats.json"), JSON.stringify({ at: new Date().toISOString(), pass, total: R.length, results: R, calls: { chat: CALLS.chat, tts: CALLS.tts } }, null, 2));
process.exit(pass === R.length ? 0 : 1);
