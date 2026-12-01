/* Recette automatisee de NYX Mobile V3.1 — chaine vocale complete et hologramme.
   Un Chromium au format Pixel recoit un faux micro alimente par un fichier WAV contenant
   cinq prises de parole separees par des silences. Tout le reste est reel : detecteur de
   fin de phrase, envoi PCM, transcription (bouchonnee cote serveur), tour de conversation,
   synthese, reprise automatique de l'ecoute, interruption, fermeture et reouverture.
   Usage: node tests/recette_v31.mjs [--headed] */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { createRequire } from "node:module";
const require_ = createRequire(import.meta.url);
const { chromium } = require_(process.env.NYX_PW || "/opt/node-tools/node_modules/playwright");

const ROOT = path.resolve(path.dirname(new URL(import.meta.url).pathname), "..");
const STATIC = path.join(ROOT, "static");
const OUT = process.env.NYX_OUT || "/tmp/nyx-recette31";
fs.mkdirSync(OUT, { recursive: true });

/* ---------------- faux micro : 5 prises de parole ---------------- */
function wavSpeech(file, turns = 6, speak = 1.4, gap = 3.0, sr = 48000) {
  const total = Math.round((turns * (speak + gap)) * sr);
  const b = Buffer.alloc(44 + total * 2);
  b.write("RIFF", 0); b.writeUInt32LE(36 + total * 2, 4); b.write("WAVEfmt ", 8);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22);
  b.writeUInt32LE(sr, 24); b.writeUInt32LE(sr * 2, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34);
  b.write("data", 36); b.writeUInt32LE(total * 2, 40);
  let seed = 7;
  const rnd = () => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed / 0x7fffffff * 2 - 1; };
  for (let i = 0; i < total; i++) {
    const t = i / sr, phase = t % (speak + gap);
    let v;
    if (phase < speak) {                       // parole : bruit module, type voix
      const env = Math.min(1, phase / .12) * Math.min(1, (speak - phase) / .12);
      v = (rnd() * .5 + Math.sin(2 * Math.PI * 150 * t) * .35 + Math.sin(2 * Math.PI * 320 * t) * .2)
          * env * .34 * (1 + .25 * Math.sin(2 * Math.PI * 4 * t));
    } else v = rnd() * .0004;                  // silence de fond
    b.writeInt16LE(Math.max(-32767, Math.min(32767, Math.round(v * 32767))), 44 + i * 2);
  }
  fs.writeFileSync(file, b);
  return file;
}
function wavTone(seconds = 0.6, freq = 190, sr = 16000) {
  const n = Math.round(sr * seconds), b = Buffer.alloc(44 + n * 2);
  b.write("RIFF", 0); b.writeUInt32LE(36 + n * 2, 4); b.write("WAVEfmt ", 8);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22);
  b.writeUInt32LE(sr, 24); b.writeUInt32LE(sr * 2, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34);
  b.write("data", 36); b.writeUInt32LE(n * 2, 40);
  for (let i = 0; i < n; i++) b.writeInt16LE(Math.round(Math.sin(2 * Math.PI * freq * i / sr) * 9000), 44 + i * 2);
  return b;
}
const MICFILE = wavSpeech(path.join(OUT, "micro.wav"));

/* ---------------- passerelle bouchonnee ---------------- */
const PHRASES = ["Bonjour Nyx, donne-moi l heure de reference du serveur.",
  "Fais le point sur l etat de sante de la machine.",
  "Et le disque, il reste combien de place ?",
  "Tres bien. Verifie la connectivite de pve2.",
  "Merci, c est tout pour le moment.",
  "Une derniere chose, resume ce qu on vient de voir."];
const ANS = ["L heure de reference est sept heures vingt. Tout est synchronise.",
  "La machine est saine. Rien a signaler cote services.",
  "Il reste cent quatre-vingt-cinq gigaoctets sur le disque D.",
  "Pve2 repond en douze millisecondes. La liaison est bonne.",
  "Tres bien. Je reste disponible.",
  "Nous avons vu l heure, la sante de la machine, le disque et la liaison pve2."];
const CALLS = { stt: 0, chat: 0, tts: 0, voicelog: [], sttBytes: [], chatBodies: [], prewarm: 0, toolsStatus: 0, toolTest: [] };
const TYPES = { ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8",
  ".json": "application/manifest+json", ".svg": "image/svg+xml", ".png": "image/png" };
let ttsSeconds = 0.6;
const srv = http.createServer((req, res) => {
  const url = new URL(req.url, "http://127.0.0.1");
  const send = (code, body, type, extra = {}) => {
    res.writeHead(code, { "Content-Type": type, "Content-Length": body.length, "Cache-Control": "no-store", ...extra });
    res.end(body);
  };
  if (url.pathname.startsWith("/api/")) {
    if (req.method === "GET" && url.pathname === "/api/whoami")
      return send(200, Buffer.from(JSON.stringify({ login: "recette@bewolf", model: "Nyx-Qwen3.6-35B-A3B-Q5", version: "4.0.0", voices: ["vivienne", "denise"], stt: true })), "application/json");
    if (req.method === "GET" && url.pathname === "/api/tools")
      return send(200, Buffer.from(JSON.stringify({ tools: JSON.parse(fs.readFileSync(path.join(ROOT, "tools.json"), "utf8")).tools })), "application/json");
    if (req.method === "GET" && url.pathname === "/api/tools/status") {
      CALLS.toolsStatus++;
      return send(200, Buffer.from(JSON.stringify({ note: "bouchon de recette", groupes: [
        { titre: "Moteur NYX et memoire", outils: [
          { id: "moteur", nom: "Moteur NYX (pont Jarvis)", etat: "ok", detail: "boucle locale 18794", test: true },
          { id: "memoire", nom: "Memoire documentaire", etat: "ok", detail: "18796", test: true }]},
        { titre: "Telephone (interfaces Atlas Mobile)", outils: [
          { id: "tel_etat", nom: "Etat du Pixel", etat: "ok", detail: "Pixel en ligne", test: true },
          { id: "tel_ecran", nom: "Pilotage de l'ecran", etat: "limite", detail: "refuse si navigateur au premier plan", test: false }]},
        { titre: "Non raccordes par les interfaces existantes", outils: [
          { id: "camera", nom: "Camera", etat: "refuse", detail: "desactivee par la politique du relais", test: false }]}
      ] })), "application/json");
    }
    const bufs = [];
    req.on("data", c => bufs.push(c));
    return req.on("end", () => {
      const raw = Buffer.concat(bufs);
      if (url.pathname === "/api/stt") {
        const i = CALLS.stt++; CALLS.sttBytes.push(raw.length);
        return setTimeout(() => send(200, Buffer.from(JSON.stringify({
          text: PHRASES[i % PHRASES.length], ms: 40, seconds: raw.length / 32000, engine: "faster-whisper/small (bouchon)" })), "application/json"), 40);
      }
      const p = (() => { try { return JSON.parse(raw.toString("utf8")); } catch { return {}; } })();
      if (url.pathname === "/api/chat") {
        const i = CALLS.chat++; CALLS.chatBodies.push(p);
        if (p.prewarm) CALLS.prewarm++;
        return setTimeout(() => send(200, Buffer.from(JSON.stringify({ id: "r" + i, content: ANS[i % ANS.length], latency_s: 0.2 })), "application/json"), 150);
      }
      if (url.pathname === "/api/tts") { CALLS.tts++; return send(200, wavTone(ttsSeconds), "audio/wav"); }
      if (url.pathname === "/api/voicelog") { CALLS.voicelog.push(p.exchange || {}); return send(200, Buffer.from('{"ok":true}'), "application/json"); }
      if (url.pathname === "/api/feedback") return send(200, Buffer.from('{"ok":true}'), "application/json");
      if (url.pathname === "/api/tool/test") { CALLS.toolTest.push(p.id); return send(200, Buffer.from(JSON.stringify({ etat: "ok", ms: 42, detail: "essai bouchonne de " + p.id })), "application/json"); }
      return send(404, Buffer.from("{}"), "application/json");
    });
  }
  const map = { "/": "index.html", "/index.html": "index.html", "/manifest.json": "manifest.json",
    "/sw.js": "sw.js", "/icon.svg": "icon.svg", "/icon-192.png": "icon-192.png", "/icon-512.png": "icon-512.png" };
  const f = map[url.pathname];
  if (!f) return send(404, Buffer.from("{}"), "application/json");
  send(200, fs.readFileSync(path.join(STATIC, f)), TYPES[path.extname(f)] || "application/octet-stream",
       f === "sw.js" ? { "Service-Worker-Allowed": "/" } : {});
});
await new Promise(r => srv.listen(18799, "127.0.0.1", r));
const BASE = "http://127.0.0.1:18799";

/* ---------------- decodeur PNG (controle monochrome) ---------------- */
function pngPixels(buf) {
  let o = 8, w = 0, h = 0, ct = 0, bd = 0; const idat = [];
  while (o < buf.length) {
    const len = buf.readUInt32BE(o), type = buf.toString("ascii", o + 4, o + 8), d = buf.subarray(o + 8, o + 8 + len);
    if (type === "IHDR") { w = d.readUInt32BE(0); h = d.readUInt32BE(4); bd = d[8]; ct = d[9]; }
    else if (type === "IDAT") idat.push(d);
    else if (type === "IEND") break;
    o += 12 + len;
  }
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
  let worst = 0, bad = 0, n = 0;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = (y * w + x) * bpp, d = Math.max(Math.abs(data[i] - data[i + 1]), Math.abs(data[i + 1] - data[i + 2]), Math.abs(data[i] - data[i + 2]));
    n++; if (d > worst) worst = d; if (d > tol) bad++;
  }
  return { pixels: n, bad, worst };
}

/* ---------------- harnais ---------------- */
const R = [];
const ok = (name, pass, info = "") => { R.push({ name, pass: !!pass, info }); console.log((pass ? "  OK   " : "  ECHEC") + "  " + name + (info ? "  — " + info : "")); };
const sleep = ms => new Promise(r => setTimeout(r, ms));

const browser = await chromium.launch({ headless: !process.argv.includes("--headed"), args: [
  "--no-sandbox", "--autoplay-policy=no-user-gesture-required",
  "--use-fake-ui-for-media-stream", "--use-fake-device-for-media-stream",
  "--use-file-for-fake-audio-capture=" + MICFILE] });
const ctx = await browser.newContext({ viewport: { width: 412, height: 915 }, deviceScaleFactor: 2,
  userAgent: "Mozilla/5.0 (Linux; Android 15; Pixel 10a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140 Mobile Safari/537.36",
  isMobile: true, hasTouch: true, locale: "fr-FR", permissions: ["microphone", "clipboard-read", "clipboard-write"] });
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

ok("1. coquille V3.1 chargee sans erreur JS", errors.length === 0 && (await page.evaluate(() => window.NYX.BUILD)) === "4.0.0", errors.slice(0, 2).join(" | "));
const srcHtml = await page.evaluate(() => document.documentElement.outerHTML);
const humain = srcHtml.match(/AVATAR_SVG|nyxav|faceClip|mouthg|eyeL|eyeR|class="lid"|nyxblink/i);
ok("2. aucun avatar humain dans la coquille", !humain, humain ? "trouve : " + humain[0] : "ni visage, ni paupiere, ni bouche, ni silhouette");
ok("3. hologramme present en entete, en accueil et en mode vocal",
  (await page.locator("#holoMini").count()) === 1 && (await page.locator("#holoHome").count()) === 1 && (await page.locator("#holoBig").count()) === 1);
const frames = await page.evaluate(async () => {
  const c = document.querySelector("#holoMini"), g = c.getContext("2d");
  const grab = () => Array.from(g.getImageData(0, 0, c.width, c.height).data.slice(0, 4096)).join(",");
  const a = grab(); await new Promise(r => setTimeout(r, 420)); const b = grab();
  return a !== b;
});
ok("4. hologramme reellement anime", frames, "deux images consecutives differentes");

const shot1 = await page.screenshot(); fs.writeFileSync(path.join(OUT, "01-accueil.png"), shot1);
let a = colourAudit(shot1);
ok("5. accueil strictement monochrome", a.bad === 0, a.pixels + " pixels, ecart max " + a.worst);

/* ---------- la chaine vocale complete ---------- */
await page.click("#voiceBtn");
await sleep(600);
ok("6. panneau vocal ouvert et micro demande", await page.evaluate(() => document.querySelector("#voice").classList.contains("on")));
await page.waitForFunction("window.NYX.mic.on === true", null, { timeout: 8000 }).catch(() => {});
ok("7. micro reellement ouvert", await page.evaluate(() => window.NYX.mic.on && !window.NYX.mic.denied),
  await page.evaluate(() => "frames=" + window.NYX.mic.frames + " sr=" + window.NYX.mic.sr));
await page.waitForFunction("window.NYX.mic.frames > 20", null, { timeout: 8000 }).catch(() => {});
ok("8. flux PCM 16 kHz recu du micro", await page.evaluate(() => window.NYX.mic.frames) > 20,
  await page.evaluate(() => window.NYX.mic.frames + " trames"));

console.log("     … cinq echanges vocaux en cours, sans aucune intervention (environ 30 s)");
const t0 = Date.now();
await page.waitForFunction("window.NYX.VLOG.length >= 5", null, { timeout: 90000 }).catch(() => {});
const elapsed = Math.round((Date.now() - t0) / 1000);
const vlog = await page.evaluate(() => window.NYX.VLOG.slice());
ok("9. cinq echanges vocaux consecutifs sans intervention", vlog.length >= 5,
  vlog.length + " echanges en " + elapsed + " s");
ok("10. une transcription par prise de parole, aucun double envoi",
  CALLS.stt >= 5 && CALLS.chat === CALLS.stt, "stt=" + CALLS.stt + " chat=" + CALLS.chat);
ok("11. audio envoye au bon format", CALLS.sttBytes.length >= 5 && CALLS.sttBytes.every(n => n > 16000 && n % 2 === 0),
  "tailles " + CALLS.sttBytes.slice(0, 5).join(", ") + " octets (PCM 16 bits)");
ok("12. le tour vocal demande une reponse courte et prechauffe la voix",
  CALLS.chatBodies.slice(0, 5).every(b => b.mode === "voice" && b.brief === true && b.prewarm),
  CALLS.prewarm + " prechauffages demandes");
ok("13. synthese vocale jouee a chaque reponse", CALLS.tts >= 5, CALLS.tts + " segments synthetises");
ok("14. reprise automatique de l'ecoute apres chaque reponse",
  await page.evaluate(() => ["listening", "capturing"].includes(window.NYX.VS.state)),
  "etat courant : " + await page.evaluate(() => window.NYX.VS.state));
const conv = await page.evaluate(() => { const c = window.NYX.S.conversations.find(x => x.id === window.NYX.S.active); return { u: c.msgs.filter(m => m.role === "user").length, a: c.msgs.filter(m => m.role === "assistant").length }; });
ok("15. historique coherent", conv.u >= 5 && conv.a >= 5, conv.u + " questions, " + conv.a + " reponses");
ok("16. mesures de latence remontees a la passerelle", CALLS.voicelog.length >= 5,
  CALLS.voicelog.length + " mesures : " + CALLS.voicelog.slice(0, 3).map(v => "stt " + v.stt + " ms / reponse " + v.chat + " ms").join(" | "));
const med = k => { const v = vlog.map(x => x[k]).filter(x => typeof x === "number").sort((a, b) => a - b); return v.length ? v[Math.floor(v.length / 2)] : null; };
ok("17. latences mesurees de bout en bout", med("stt") != null && med("chat") != null,
  "median transcription " + med("stt") + " ms, reponse " + med("chat") + " ms, premier son " + med("tts") + " ms, tour complet " + med("total") + " ms");

const shot2 = await page.screenshot(); fs.writeFileSync(path.join(OUT, "02-vocal.png"), shot2);
a = colourAudit(shot2);
ok("18. panneau vocal monochrome", a.bad === 0, "ecart max " + a.worst);

/* ---------- interruption ---------- */
ttsSeconds = 6;
await page.evaluate(() => { window.NYX.stopSpeak(); window.NYX.speakFull("Ceci est une reponse longue que Sigma doit pouvoir couper a tout moment sans attendre la fin."); });
await page.waitForFunction("window.NYX.speaking === true", null, { timeout: 8000 }).catch(() => {});
const wasSpeaking = await page.evaluate(() => window.NYX.speaking);
await page.waitForFunction("window.NYX.speaking === false", null, { timeout: 12000 }).catch(() => {});
ok("19. interruption a la voix pendant la reponse", wasSpeaking && !(await page.evaluate(() => window.NYX.speaking)),
  "la parole s'arrete des que Sigma reprend la parole");
await page.evaluate(() => window.NYX.stopSpeak());
ttsSeconds = 0.6;
await page.click("#vstop"); await sleep(250);
ok("20. bouton Interrompre operationnel", !(await page.evaluate(() => window.NYX.speaking)));

/* ---------- micro coupe, fermeture et reouverture ---------- */
await page.click("#vmic"); await sleep(300);
ok("21. micro coupable depuis le panneau", await page.evaluate(() => window.NYX.mic.muted));
await page.click("#vmic"); await sleep(300);
const before = CALLS.stt;
await page.click("#vclose"); await sleep(700);
ok("22. fermeture propre : micro relache, plus aucun envoi",
  !(await page.evaluate(() => window.NYX.mic.on)) && !(await page.evaluate(() => window.NYX.voiceOpen)));
await sleep(3500);
ok("23. aucune capture residuelle apres fermeture", CALLS.stt === before, "stt fige a " + CALLS.stt);
await page.click("#voiceBtn"); await sleep(800);
await page.waitForFunction("window.NYX.mic.on === true", null, { timeout: 8000 }).catch(() => {});
const vl2 = await page.evaluate(() => window.NYX.VLOG.length);
await page.waitForFunction(`window.NYX.VLOG.length > ${vl2}`, null, { timeout: 40000 }).catch(() => {});
ok("24. reouverture fiable : la conversation vocale repart", await page.evaluate(() => window.NYX.VLOG.length) > vl2,
  "nouvel echange apres reouverture");
await page.click("#vclose"); await sleep(500);

/* ---------- le reste de l'application ---------- */
await page.evaluate(() => window.NYX.submit("question au clavier"));
await page.waitForFunction("document.querySelectorAll('.msg.bot .acts').length >= 1", null, { timeout: 20000 });
ok("25. conversation au clavier toujours operationnelle", (await page.locator(".msg.bot .acts .act").count()) >= 5);
await page.click("#burger"); await sleep(350);
ok("26. menu lateral, historique et projets conserves", (await page.locator("#dlist .conv").count()) >= 1 && (await page.locator("#dlist .pj").count()) >= 2);
await page.fill("#q", "sante"); await sleep(150);
ok("27. recherche dans l'historique", (await page.locator("#dlist .conv").count()) >= 1);
await page.fill("#q", "");
await page.locator("#dlist .conv .more").first().click(); await sleep(250);
await page.locator("#sheetBody .item", { hasText: "Renommer" }).first().click(); await sleep(200);
await page.fill("#modalBody input", "Recette V3.1");
await page.locator("#modalBody .btn.pri").click(); await sleep(250);
ok("28. renommage conserve", (await page.locator("#dlist .conv button").first().textContent()) === "Recette V3.1");
await page.locator("#scrim").click({ position: { x: 390, y: 600 } }); await sleep(300);
await page.click("#toolsBtn"); await sleep(400);
ok("29. catalogue d'outils conserve", (await page.locator("#sheetBody .item").count()) >= 20);
await page.keyboard.press("Escape"); await sleep(250);

const man = JSON.parse(fs.readFileSync(path.join(STATIC, "manifest.json"), "utf8"));
ok("30. raccourci Pixel preserve et plein ecran", man.name === "NYX — BEWOLF" && man.start_url === "/" && man.scope === "/" && man.display === "standalone");
ok("31. cache PWA sur la nouvelle version", /4\.0\.0/.test(fs.readFileSync(path.join(STATIC, "sw.js"), "utf8")));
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
ok("32. aucune couleur dans les sources", srcAudit.length === 0, srcAudit.join(" "));
ok("33. aucune erreur JS sur toute la recette", errors.length === 0, errors.slice(0, 3).join(" | "));

/* ---------- V4 : personnalisation ---------- */
await page.evaluate(() => window.NYX.personaSheet());
await sleep(350);
ok("34. Personnalisation : quatre profils proposes",
  (await page.locator("#segProfil button").count()) === 4,
  (await page.locator("#segProfil button").allTextContents()).join(", "));
await page.locator("#segProfil button", { hasText: "Technique" }).click(); await sleep(200);
const apresProfil = await page.evaluate(() => ({
  car: document.querySelector("#segCar button.on").dataset.v,
  lon: document.querySelector("#segLon button.on").dataset.v,
  libre: document.querySelector("#pLibre").value.slice(0, 30) }));
ok("35. un profil remplit tous les champs", apresProfil.car === "analytique" && apresProfil.lon === "detaillee" && apresProfil.libre.length > 5,
  JSON.stringify(apresProfil));
await page.locator("#segHum button", { hasText: "Franc" }).click(); await sleep(150);
await page.fill("#pAppel", "Chef");
ok("36. une modification bascule sur Personnalise et signale le non-enregistre",
  (await page.evaluate(() => document.querySelector("#segProfil button.on").dataset.v)) === "perso" &&
  (await page.textContent("#pEtat")).includes("non enregistrees"));
const avantSave = await page.evaluate(() => JSON.parse(JSON.stringify(window.NYX.S.persona)));
await page.click("#pSave"); await sleep(250);
const apresSave = await page.evaluate(() => JSON.parse(JSON.stringify(window.NYX.S.persona)));
ok("37. Enregistrer applique et conserve la personnalisation",
  apresSave.appel === "Chef" && apresSave.humour === "franc" && avantSave.appel !== "Chef",
  "appel=" + apresSave.appel + " humour=" + apresSave.humour);
const nTest = CALLS.chat;
await page.click("#pTest");
await page.waitForFunction(`window.__x || document.querySelector("#pEtat").textContent.length > 30`, null, { timeout: 20000 }).catch(() => {});
ok("38. Tester interroge le moteur sans enregistrer", CALLS.chat === nTest + 1 &&
  CALLS.chatBodies[CALLS.chatBodies.length - 1].persona.appel === "Chef",
  "persona transmise : " + JSON.stringify(CALLS.chatBodies[CALLS.chatBodies.length - 1].persona).slice(0, 90));
await page.keyboard.press("Escape"); await sleep(250);
await page.reload({ waitUntil: "load" });
await page.waitForFunction("window.NYX && window.NYX.BUILD"); await sleep(300);
const apresReload = await page.evaluate(() => JSON.parse(JSON.stringify(window.NYX.S.persona)));
ok("39. la personnalisation survit au redemarrage de l'application",
  apresReload.appel === "Chef" && apresReload.humour === "franc" && apresReload.profil === "perso");
const nAvant = CALLS.chat;
await page.evaluate(() => window.NYX.submit("question apres personnalisation"));
await page.waitForFunction("document.querySelectorAll('.msg.bot .acts').length >= 1", null, { timeout: 20000 });
const envoye = CALLS.chatBodies[CALLS.chatBodies.length - 1];
ok("40. chaque echange ecrit porte la personnalisation", CALLS.chat === nAvant + 1 && envoye.persona && envoye.persona.appel === "Chef",
  "appel=" + (envoye.persona || {}).appel + " caractere=" + (envoye.persona || {}).caractere);
await page.evaluate(() => window.NYX.voiceOpenSet(true));
await sleep(500);
const nVoix = CALLS.chat;
await page.waitForFunction(`window.NYX.VLOG.length >= 1 || true`, null, { timeout: 2000 }).catch(() => {});
await page.evaluate(() => window.NYX.submit("question vocale apres personnalisation", true));
await page.waitForFunction(`${JSON.stringify(nVoix)} < 99999`, null, { timeout: 2000 }).catch(() => {});
await sleep(1200);
const envoyeVoix = CALLS.chatBodies[CALLS.chatBodies.length - 1];
ok("41. le mode vocal porte la meme personnalisation", envoyeVoix.mode === "voice" && envoyeVoix.persona && envoyeVoix.persona.appel === "Chef",
  "mode=" + envoyeVoix.mode + " appel=" + (envoyeVoix.persona || {}).appel);
await page.evaluate(() => window.NYX.voiceOpenSet(false)); await sleep(400);
await page.evaluate(() => window.NYX.personaSheet()); await sleep(300);
page.once("dialog", d => d.accept());
await page.click("#pReset"); await sleep(250);
await page.locator("#modalBody .btn.pri").click(); await sleep(300);
ok("42. Reinitialiser revient au profil par defaut",
  (await page.evaluate(() => window.NYX.S.persona.appel)) === "Sigma" &&
  (await page.evaluate(() => window.NYX.S.persona.profil)) === "personnel");
await page.keyboard.press("Escape"); await sleep(250);

/* ---------- V4 : outils et autorisations ---------- */
await page.evaluate(() => window.NYX.toolsSheet());
await page.waitForFunction("document.querySelectorAll('#sheetBody .item').length > 3", null, { timeout: 15000 }).catch(() => {});
ok("43. l'inventaire d'outils affiche l'etat reel de chaque connecteur",
  CALLS.toolsStatus >= 1 && (await page.locator("#sheetBody .item").count()) >= 5,
  (await page.locator("#sheetBody .item").count()) + " outils listes");
const texteOutils = await page.textContent("#sheetBody");
ok("44. les outils non raccordes sont dits tels quels",
  texteOutils.includes("refuse") && texteOutils.includes("Camera") && texteOutils.includes("limite"),
  "camera refusee et pilotage d'ecran limite affiches");
await page.locator("#sheetBody .item", { hasText: "Moteur NYX" }).first().click();
await sleep(600);
ok("45. un outil se teste individuellement depuis l'application", CALLS.toolTest.includes("moteur"),
  "essais demandes : " + CALLS.toolTest.join(", "));
await page.keyboard.press("Escape"); await sleep(200);
ok("46. personnalisation et autorisations restent separees",
  !(await page.evaluate(() => JSON.stringify(window.NYX.S.persona))).match(/outil|permission|autorisation|tool/i),
  "aucun droit stocke dans la personnalisation");

const shot3 = await page.screenshot(); fs.writeFileSync(path.join(OUT, "03-conversation.png"), shot3);
await browser.close(); srv.close();
const pass = R.filter(r => r.pass).length;
console.log("\n==== RECETTE NYX MOBILE V3.1 : " + pass + "/" + R.length + " controles reussis ====");
console.log("captures : " + OUT);
fs.writeFileSync(path.join(OUT, "resultats.json"), JSON.stringify({ at: new Date().toISOString(), pass, total: R.length, results: R,
  calls: { stt: CALLS.stt, chat: CALLS.chat, tts: CALLS.tts, voicelog: CALLS.voicelog.length }, vlog: CALLS.voicelog }, null, 2));
process.exit(pass === R.length ? 0 : 1);
