// RAVERS venue: one 3D room for the map and every ticket's view. SPIKE: throwaway look test.
import * as THREE from "three";
import { EffectComposer } from "three/examples/jsm/postprocessing/EffectComposer.js";
import { RenderPass } from "three/examples/jsm/postprocessing/RenderPass.js";
import { UnrealBloomPass } from "three/examples/jsm/postprocessing/UnrealBloomPass.js";
import { OutputPass } from "three/examples/jsm/postprocessing/OutputPass.js";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";

const RED = new THREE.Color("#F2051F");
const BONE = new THREE.Color("#F5F2EA");

// Same shape as the app's VenuePlan JSON (kotlinx), so Android can pass it straight in.
const SAMPLE = {
  min_x: -20, max_x: 20, min_z: -7, max_z: 32,
  stage: { x0: -9, z0: -6, x1: 9, z1: 0 },
  zones: [
    { id: "pit", name: "FRONT PIT", color: "#F2051F", area: { x0: -9, z0: 1, x1: 9, z1: 8 }, capacity: 150, crowd_density: 2.4 },
    { id: "floor", name: "MAIN FLOOR", color: "#5CE1E6", area: { x0: -16, z0: 10, x1: 16, z1: 22 }, capacity: 600, crowd_density: 1.5 },
    { id: "deck", name: "VIP DECK", color: "#FFC34D", area: { x0: -8, z0: 24.5, x1: 8, z1: 30.5 }, elevation: 2.4, capacity: 60, crowd_density: 0.6 },
  ],
  landmarks: [
    { label: "BAR", x: -17.5, z: 16 }, { label: "WATER", x: 17.5, z: 9 },
    { label: "MEDIC", x: 17.5, z: 27 }, { label: "EXIT", x: -15, z: 30.5 },
  ],
};
const SAMPLE_OFFERS = { pit: { price: "₹2,499", left: 12 }, floor: { price: "₹799", left: 240 }, deck: { price: "₹5,999", left: 8 } };

const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
const canvas = document.getElementById("c");
const titleEl = document.getElementById("title");
const backEl = document.getElementById("back");
const hintEl = document.getElementById("hint");

const renderer = new THREE.WebGLRenderer({ canvas, antialias: false, powerPreference: "high-performance" });
renderer.setPixelRatio(Math.min(devicePixelRatio, 1.5));
renderer.toneMapping = THREE.ACESFilmicToneMapping;
renderer.toneMappingExposure = 1.05;

const scene = new THREE.Scene();
scene.background = new THREE.Color("#050507");
scene.fog = new THREE.FogExp2("#08060a", 0.018);
const camera = new THREE.PerspectiveCamera(50, 1, 0.1, 300);

const composer = new EffectComposer(renderer);
composer.addPass(new RenderPass(scene, camera));
const bloom = new UnrealBloomPass(new THREE.Vector2(256, 256), 0.85, 0.55, 0.62);
composer.addPass(bloom);
composer.addPass(new OutputPass());

// A party's look. "default" is the generic room; organizers will pick or tune these (spike: Void Frequency only).
const THEMES = {
  default: { id: "default", title: "Venue", led: 0, beams: ["#F2051F", "#F5F2EA", "#F2051F"], beamWidth: 2.6, heads: 8,
    fog: "#08060a", fogDensity: 0.018, sky: "#2a2633", lasers: false, wallText: null, artists: [] },
  void: { id: "void", title: "VOID FREQUENCY", led: 1, beams: ["#F2051F"], beamWidth: 0.9, heads: 12,
    fog: "#120205", fogDensity: 0.03, sky: "#3a0a12", lasers: true, wallText: ["WAREHOUSE 7", "PEENYA INDUSTRIAL AREA"],
    artists: ["NULLPOINT", "TREMOR KAUR", "ARKA"] },
};
let theme = new URLSearchParams(location.search).get("theme") === "void" ? THEMES.void : THEMES.default;
let plan = SAMPLE, offers = SAMPLE_OFFERS, heldZone = null;
const room = new THREE.Group();
scene.add(room);
const animated = []; // fn(t, dt)
let zoneMeshes = [];  // raycast targets
let zoneById = {};
let crowd = null;

// ───────────── textures ─────────────

function concreteTexture() {
  const c = document.createElement("canvas"); c.width = c.height = 512;
  const g = c.getContext("2d");
  g.fillStyle = "#121216"; g.fillRect(0, 0, 512, 512);
  const img = g.getImageData(0, 0, 512, 512);
  for (let i = 0; i < img.data.length; i += 4) {
    const n = (Math.random() - 0.5) * 18;
    img.data[i] += n; img.data[i + 1] += n; img.data[i + 2] += n + 1;
  }
  g.putImageData(img, 0, 0);
  // Poured-slab seams.
  g.strokeStyle = "rgba(0,0,0,.55)"; g.lineWidth = 2;
  for (let p = 0; p <= 512; p += 128) { g.beginPath(); g.moveTo(p, 0); g.lineTo(p, 512); g.stroke(); g.beginPath(); g.moveTo(0, p); g.lineTo(512, p); g.stroke(); }
  for (let k = 0; k < 40; k++) { // scuffs
    g.fillStyle = `rgba(255,255,255,${Math.random() * 0.025})`;
    g.beginPath(); g.ellipse(Math.random() * 512, Math.random() * 512, 20 + Math.random() * 60, 6 + Math.random() * 20, Math.random() * 3, 0, 7); g.fill();
  }
  const t = new THREE.CanvasTexture(c);
  t.wrapS = t.wrapT = THREE.RepeatWrapping; t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 4;
  return t;
}

function labelTexture(lines, accent) {
  const c = document.createElement("canvas");
  const s = 2;
  const g = c.getContext("2d");
  g.font = `700 ${22 * s}px system-ui, sans-serif`;
  const w1 = g.measureText(lines[0]).width;
  g.font = `600 ${19 * s}px ui-monospace, monospace`;
  const w2 = lines[1] ? g.measureText(lines[1]).width : 0;
  const pad = 16 * s, dot = 14 * s;
  c.width = Math.ceil(pad * 2 + dot + 10 * s + w1 + (w2 ? 14 * s + w2 : 0));
  c.height = 46 * s;
  const r = c.height / 2;
  g.fillStyle = "rgba(10,10,13,.86)";
  g.beginPath(); g.roundRect(1, 1, c.width - 2, c.height - 2, r); g.fill();
  g.strokeStyle = "rgba(255,255,255,.16)"; g.lineWidth = 2; g.stroke();
  g.fillStyle = accent; g.beginPath(); g.arc(pad + dot / 2, c.height / 2, dot / 2, 0, 7); g.fill();
  g.textBaseline = "middle";
  g.font = `700 ${22 * s}px system-ui, sans-serif`; g.fillStyle = "#F5F2EA";
  g.fillText(lines[0], pad + dot + 10 * s, c.height / 2 + s);
  if (lines[1]) { g.font = `600 ${19 * s}px ui-monospace, monospace`; g.fillStyle = "#C4BDAC"; g.fillText(lines[1], pad + dot + 24 * s + w1, c.height / 2 + s); }
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace;
  return { tex: t, aspect: c.width / c.height };
}

function sprite(lines, accent, height) {
  const { tex, aspect } = labelTexture(lines, accent);
  const m = new THREE.SpriteMaterial({ map: tex, transparent: true, depthTest: false, fog: false });
  const s = new THREE.Sprite(m);
  s.scale.set(height * aspect, height, 1);
  s.renderOrder = 10;
  return s;
}

// ───────────── materials ─────────────

const mat = {
  floor: new THREE.MeshStandardMaterial({ map: concreteTexture(), roughness: 0.42, metalness: 0.25 }),
  wall: new THREE.MeshStandardMaterial({ color: "#0d0d11", roughness: 0.9 }),
  steel: new THREE.MeshStandardMaterial({ color: "#8f8a99", roughness: 0.35, metalness: 0.9 }),
  black: new THREE.MeshStandardMaterial({ color: "#0b0b0e", roughness: 0.6, metalness: 0.2 }),
  deck: new THREE.MeshStandardMaterial({ color: "#16161c", roughness: 0.5, metalness: 0.3 }),
  person: new THREE.MeshStandardMaterial({ color: "#1a1a20", roughness: 0.75, metalness: 0.05 }),
};

function emissive(color, strength = 2.2) {
  return new THREE.MeshBasicMaterial({ color: new THREE.Color(color).multiplyScalar(strength), toneMapped: false });
}

// LED wall: techno visuals — bars that bounce to a fake kick, sweeping chevrons, scanlines.
const ledMaterial = new THREE.ShaderMaterial({
  uniforms: { uTime: { value: 0 }, uMode: { value: 0 }, uText: { value: null } },
  toneMapped: false,
  vertexShader: `varying vec2 vUv; void main(){ vUv = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position,1.); }`,
  fragmentShader: `
    varying vec2 vUv; uniform float uTime; uniform float uMode; uniform sampler2D uText;
    float hash(float n){ return fract(sin(n)*43758.5453); }
    vec3 voidWall(vec2 uv){
      float beat = pow(1.0 - fract(uTime * 2.1), 4.0);
      // The blade: one vertical red line that swells on the kick.
      float w = 0.0025 + 0.006 * beat;
      float blade = smoothstep(w, 0.0, abs(uv.x - 0.5)) * 3.2 + smoothstep(0.08, 0.0, abs(uv.x - 0.5)) * 0.25 * (0.4 + beat);
      // Artist names crawl across the bottom third, half lit.
      vec2 tuv = vec2(fract(uv.x * 0.9 + uTime * 0.035), (uv.y - 0.06) / 0.22);
      float txt = (tuv.y > 0.0 && tuv.y < 1.0) ? texture2D(uText, tuv).r : 0.0;
      // Dead pixels and a slow scan, so it reads as an LED panel and not a flat colour.
      float scan = smoothstep(0.0, 0.02, abs(fract(uv.y * 0.5 - uTime * 0.15) - 0.5) - 0.47) * 0.15;
      float grid = 0.85 + 0.15 * step(0.5, fract(uv.y * 90.0)) * step(0.5, fract(uv.x * 210.0));
      vec3 red = vec3(1.0, 0.02, 0.07);
      return (red * (blade + txt * 0.9 + scan) ) * grid;
    }
    void main(){
      vec2 uv = vUv;
      if (uMode > 0.5) { gl_FragColor = vec4(voidWall(uv), 1.0); return; }
      float beat = pow(1.0 - fract(uTime * 2.1), 3.0);            // 126 BPM kick
      float col = floor(uv.x * 28.0);
      float lvl = 0.25 + 0.6 * hash(col + floor(uTime * 4.2)) * (0.6 + 0.4 * beat);
      float bars = step(uv.y, lvl) * step(0.18, fract(uv.x * 28.0));
      float chev = smoothstep(0.92, 1.0, fract(abs(uv.x - 0.5) * 3.0 - uv.y * 1.5 + uTime * 0.6));
      float ring = smoothstep(0.04, 0.0, abs(length((uv - vec2(0.5, 0.55)) * vec2(2.4, 1.0)) - fract(uTime * 0.5) * 1.4));
      float scan = 0.82 + 0.18 * step(0.5, fract(uv.y * 90.0));
      vec3 red = vec3(1.0, 0.03, 0.09);
      vec3 bone = vec3(0.96, 0.95, 0.92);
      vec3 c = red * (bars * 1.7 + chev * 0.9) + bone * ring * 1.6;
      c += red * 0.10 * beat;
      c *= scan;
      gl_FragColor = vec4(c, 1.0);
    }`,
});

// Light beam: additive cone, brightest at the lamp, soft at the edges.
function beamMaterial(color) {
  return new THREE.ShaderMaterial({
    uniforms: { uColor: { value: new THREE.Color(color) }, uLen: { value: 30 }, uGain: { value: 0.55 } },
    transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, side: THREE.DoubleSide, toneMapped: false,
    vertexShader: `
      varying float vT; varying vec3 vN; varying vec3 vV; uniform float uLen;
      void main(){
        vT = position.z / uLen;
        vec4 mv = modelViewMatrix * vec4(position, 1.0);
        vN = normalize(normalMatrix * normal); vV = normalize(-mv.xyz);
        gl_Position = projectionMatrix * mv;
      }`,
    fragmentShader: `
      varying float vT; varying vec3 vN; varying vec3 vV; uniform vec3 uColor; uniform float uGain;
      void main(){
        float edge = pow(abs(dot(vN, vV)), 1.6);
        float fall = pow(1.0 - clamp(vT, 0.0, 1.0), 1.4);
        gl_FragColor = vec4(uColor * edge * fall * uGain, 1.0);
      }`,
  });
}

// ───────────── building the room ─────────────

function clearRoom() {
  room.traverse((o) => { if (o.geometry) o.geometry.dispose(); });
  room.clear(); animated.length = 0; zoneMeshes = []; zoneById = {};
}

function textTexture(lines, w, h, font, color, align = "center") {
  const c = document.createElement("canvas"); c.width = w; c.height = h;
  const g = c.getContext("2d"); g.fillStyle = color; g.textBaseline = "middle"; g.textAlign = align;
  lines.forEach((l, i) => { g.font = font(i); g.fillText(l, align === "center" ? w / 2 : 20, h * (i + 0.5) / lines.length); });
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; return t;
}

function build() {
  clearRoom();
  scene.fog.color.set(theme.fog); scene.fog.density = theme.fogDensity; scene.background.set(theme.fog).multiplyScalar(0.4);
  ledMaterial.uniforms.uMode.value = theme.led;
  if (theme.led) {
    const names = (theme.artists.length ? theme.artists : [theme.title]).join("   ·   ") + "   ·   ";
    const t = textTexture([names], 2048, 128, () => "800 92px system-ui, sans-serif", "#fff", "left");
    t.wrapS = THREE.RepeatWrapping; t.colorSpace = THREE.NoColorSpace;
    ledMaterial.uniforms.uText.value = t;
  }
  const p = plan, st = p.stage;
  const W = p.max_x - p.min_x, D = p.max_z - p.min_z, cx = (p.max_x + p.min_x) / 2, cz = (p.max_z + p.min_z) / 2;
  const H = 12;

  // Floor and shell.
  const fm = mat.floor.clone(); fm.map = mat.floor.map.clone(); fm.map.repeat.set(W / 8, D / 8); fm.map.needsUpdate = true;
  const floor = new THREE.Mesh(new THREE.PlaneGeometry(W, D), fm);
  floor.rotation.x = -Math.PI / 2; floor.position.set(cx, 0, cz); room.add(floor);
  const back = new THREE.Mesh(new THREE.PlaneGeometry(W, H), mat.wall); back.position.set(cx, H / 2, p.min_z); room.add(back);
  for (const sx of [p.min_x, p.max_x]) {
    const side = new THREE.Mesh(new THREE.PlaneGeometry(D, H), mat.wall);
    side.position.set(sx, H / 2, cz); side.rotation.y = sx < 0 ? Math.PI / 2 : -Math.PI / 2; room.add(side);
    // Wall ribs, so the side walls read as a warehouse and not a void.
    for (let z = p.min_z + 3; z < p.max_z; z += 6) {
      const rib = new THREE.Mesh(new THREE.BoxGeometry(0.35, H, 0.35), mat.black);
      rib.position.set(sx + (sx < 0 ? 0.18 : -0.18), H / 2, z); room.add(rib);
    }
  }
  // Roof trusses (open ceiling so the overview can see in).
  const roofGeo = [];
  for (let z = p.min_z + 4; z < p.max_z; z += 8) {
    const g = new THREE.BoxGeometry(W, 0.18, 0.18); g.translate(cx, H, z); roofGeo.push(g);
    const g2 = new THREE.BoxGeometry(W, 0.12, 0.12); g2.translate(cx, H - 1.1, z); roofGeo.push(g2);
    for (let x = p.min_x; x <= p.max_x; x += 2) {
      const d = new THREE.BoxGeometry(0.07, 1.5, 0.07); d.rotateZ(((x / 2) % 2 ? 1 : -1) * 0.75); d.translate(x, H - 0.55, z); roofGeo.push(d);
    }
  }
  room.add(new THREE.Mesh(mergeGeometries(roofGeo), mat.black));

  buildStage(st);
  if (theme.wallText) { // stencil on the side wall, like the warehouse's own signage
    const t = textTexture(theme.wallText, 1024, 256, (i) => (i ? "600 46px ui-monospace, monospace" : "900 150px system-ui, sans-serif"), "rgba(225,220,210,.55)");
    const sign = new THREE.Mesh(new THREE.PlaneGeometry(16, 4), new THREE.MeshStandardMaterial({ map: t, transparent: true, roughness: 1 }));
    sign.position.set(p.min_x + 0.05, 7.2, cz + 2); sign.rotation.y = Math.PI / 2; room.add(sign);
  }
  if (theme.lasers) buildLasers(st);
  buildZones(p);
  buildLandmarks(p);
  buildCrowd(p);

  // Lights: low ambient, a red stage wash, a cool fill from the back, warm bars.
  room.add(new THREE.HemisphereLight(theme.sky, "#050505", 0.55));
  const wash = new THREE.PointLight(RED, 220, 40, 1.6); wash.position.set(st.x0 + (st.x1 - st.x0) / 2, 7, st.z1 + 2); room.add(wash);
  const fill = new THREE.PointLight(theme.lasers ? "#ff2040" : "#4057ff", theme.lasers ? 40 : 90, 60, 1.4); fill.position.set(0, 9, p.max_z - 3); room.add(fill);
  animated.push((t) => { wash.intensity = 160 + 120 * Math.pow(1 - ((t * 2.1) % 1), 3); });
}

function buildStage(st) {
  const sw = st.x1 - st.x0, sd = st.z1 - st.z0, scx = (st.x0 + st.x1) / 2, H = 1.2;
  const deck = new THREE.Mesh(new THREE.BoxGeometry(sw, H, sd), mat.deck); deck.position.set(scx, H / 2, st.z0 + sd / 2); room.add(deck);
  const lip = new THREE.Mesh(new THREE.BoxGeometry(sw, 0.06, 0.06), emissive(RED, 3)); lip.position.set(scx, H, st.z1); room.add(lip);
  // Light strip under the lip, spilling onto the floor.
  const under = new THREE.Mesh(new THREE.BoxGeometry(sw, 0.04, 0.04), emissive(RED, 2)); under.position.set(scx, 0.05, st.z1 + 0.05); room.add(under);

  // LED wall.
  const lw = Math.min(sw * 0.8, 16), lh = lw * 0.42;
  const led = new THREE.Mesh(new THREE.PlaneGeometry(lw, lh), ledMaterial); led.position.set(scx, H + 1.2 + lh / 2, st.z0 + 0.4); room.add(led);
  const frame = new THREE.Mesh(new THREE.BoxGeometry(lw + 0.4, lh + 0.4, 0.2), mat.black); frame.position.set(scx, led.position.y, st.z0 + 0.28); room.add(frame);
  animated.push((t) => { ledMaterial.uniforms.uTime.value = t; });

  // DJ booth: riser, booth, decks with glowing platters, the DJ.
  const booth = new THREE.Mesh(new THREE.BoxGeometry(3.2, 1.1, 1.1), mat.black); booth.position.set(scx, H + 0.55, st.z0 + sd * 0.55); room.add(booth);
  const front = new THREE.Mesh(new THREE.PlaneGeometry(3.2, 0.9), theme.lasers ? new THREE.MeshStandardMaterial({ color: "#0a0a0c", roughness: 0.4, metalness: 0.6 }) : emissive("#F5F2EA", 0.25)); front.position.set(scx, H + 0.55, booth.position.z + 0.56); room.add(front);
  for (const dx of [-1, 0, 1]) {
    const pl = new THREE.Mesh(new THREE.CylinderGeometry(0.25, 0.25, 0.03, 24), emissive(dx ? "#ffffff" : RED, dx ? 0.8 : 2));
    pl.position.set(scx + dx * 0.95, H + 1.12, booth.position.z); room.add(pl);
  }
  const dj = person(1.0); dj.position.set(scx, H, booth.position.z - 0.75); room.add(dj);
  animated.push((t) => { dj.position.y = H + Math.abs(Math.sin(t * Math.PI * 2.1)) * 0.06; dj.rotation.z = Math.sin(t * 2.1) * 0.05; });

  // Speaker line arrays hanging either side.
  for (const sx of [st.x0 - 1.2, st.x1 + 1.2]) {
    for (let i = 0; i < 8; i++) {
      const box = new THREE.Mesh(new THREE.BoxGeometry(1.4, 0.45, 0.9), mat.black);
      box.position.set(sx, 8.5 - i * 0.48, st.z1 - 0.5 - i * 0.02); box.rotation.x = i * 0.035; room.add(box);
      const grill = new THREE.Mesh(new THREE.PlaneGeometry(1.3, 0.36), new THREE.MeshStandardMaterial({ color: "#050506", roughness: 1 }));
      grill.position.set(sx, box.position.y, box.position.z + 0.46); grill.rotation.x = box.rotation.x; room.add(grill);
    }
    for (let i = 0; i < 2; i++) { // subs on the floor
      const sub = new THREE.Mesh(new THREE.BoxGeometry(1.6, 1.0, 1.2), mat.black); sub.position.set(sx, 0.5 + i * 1.0, st.z1 + 0.8); room.add(sub);
    }
  }

  // Front truss with moving heads and their beams.
  const span = st.x1 - st.x0 + 3, ty = 9.6, tz = st.z1 - 0.3;
  const tg = [];
  for (const dy of [0, 0.6]) for (const dz of [-0.3, 0.3]) { const g = new THREE.CylinderGeometry(0.05, 0.05, span, 6); g.rotateZ(Math.PI / 2); g.translate(scx, ty + dy, tz + dz); tg.push(g); }
  for (let x = scx - span / 2; x < scx + span / 2; x += 0.6) { const g = new THREE.CylinderGeometry(0.025, 0.025, 0.85, 4); g.rotateZ(0.78); g.translate(x + 0.3, ty + 0.3, tz + 0.3); tg.push(g); }
  for (const sx of [scx - span / 2, scx + span / 2]) for (const dx of [-0.3, 0.3]) for (const dz of [-0.3, 0.3]) { const g = new THREE.CylinderGeometry(0.05, 0.05, ty + 0.6, 6); g.translate(sx + dx, (ty + 0.6) / 2, tz + dz); tg.push(g); }
  room.add(new THREE.Mesh(mergeGeometries(tg), mat.steel));

  const heads = theme.heads, len = 34;
  const coneGeo = new THREE.ConeGeometry(theme.beamWidth, len, 28, 1, true); coneGeo.translate(0, -len / 2, 0); coneGeo.rotateX(-Math.PI / 2);
  for (let i = 0; i < heads; i++) {
    const x = scx - span / 2 + 1.5 + (span - 3) * i / (heads - 1);
    const color = theme.beams[i % theme.beams.length];
    const lamp = new THREE.Mesh(new THREE.SphereGeometry(0.16, 12, 8), emissive(color, 4)); lamp.position.set(x, ty - 0.25, tz); room.add(lamp);
    const beam = new THREE.Mesh(coneGeo, beamMaterial(color)); beam.position.copy(lamp.position); room.add(beam);
    beam.material.uniforms.uLen.value = len;
    const target = new THREE.Vector3();
    animated.push((t) => {
      const ph = t * 0.55 + i * 0.9;
      target.set(x * 0.5 + Math.sin(ph) * 9, 0, 8 + Math.cos(ph * 0.8 + i) * 8);
      beam.lookAt(target);
      beam.material.uniforms.uGain.value = 0.35 + 0.35 * Math.pow(1 - ((t * 2.1 + (i % 2) * 0.5) % 1), 2);
    });
  }
}

function buildLasers(st) {
  const scx = (st.x0 + st.x1) / 2, src = new THREE.Vector3(scx, 5.2, st.z0 + 0.6);
  const red = emissive("#F2051F", 6);
  // Vertical blade from the deck to the roof, in front of the wall: the poster's line.
  const blade = new THREE.Mesh(new THREE.BoxGeometry(0.03, 11, 0.03), red); blade.position.set(scx, 6.7, st.z0 + 0.7); room.add(blade);
  const glow = new THREE.Mesh(new THREE.PlaneGeometry(1.6, 11), new THREE.ShaderMaterial({
    transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, toneMapped: false,
    vertexShader: `varying vec2 vUv; void main(){ vUv = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position,1.); }`,
    fragmentShader: `varying vec2 vUv; void main(){ float d = abs(vUv.x - .5) * 2.; gl_FragColor = vec4(vec3(1., .02, .07) * pow(1. - d, 6.) * .9, 1.); }`,
  }));
  glow.position.copy(blade.position); room.add(glow);

  // Fan: thin beams plus a faint sheet between them, tilting slowly over the crowd.
  const fan = new THREE.Group(); fan.position.copy(src); room.add(fan);
  const n = 22, spread = 1.6, len = 46;
  const lineMat = new THREE.MeshBasicMaterial({ color: new THREE.Color("#F2051F").multiplyScalar(6), toneMapped: false, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false });
  const lineGeo = new THREE.CylinderGeometry(0.012, 0.012, len, 4); lineGeo.translate(0, len / 2, 0); lineGeo.rotateX(Math.PI / 2);
  for (let i = 0; i < n; i++) {
    const l = new THREE.Mesh(lineGeo, lineMat); l.rotation.y = -spread / 2 + spread * i / (n - 1); fan.add(l);
  }
  const sheetGeo = new THREE.BufferGeometry(); const pts = [0, 0, 0];
  for (let i = 0; i < 33; i++) { const a = -spread / 2 + spread * i / 32; pts.push(Math.sin(a) * len, 0, Math.cos(a) * len); }
  const idx = []; for (let i = 1; i < 33; i++) idx.push(0, i, i + 1);
  sheetGeo.setAttribute("position", new THREE.Float32BufferAttribute(pts, 3)); sheetGeo.setIndex(idx);
  const sheetMat = new THREE.ShaderMaterial({
    uniforms: { uGain: { value: 0.12 } }, transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, side: THREE.DoubleSide, toneMapped: false,
    vertexShader: `varying float vD; void main(){ vD = length(position.xz) / ${len.toFixed(1)}; gl_Position = projectionMatrix * modelViewMatrix * vec4(position,1.); }`,
    fragmentShader: `varying float vD; uniform float uGain; void main(){ gl_FragColor = vec4(vec3(1., .02, .07) * (1. - vD) * uGain, 1.); }`,
  });
  fan.add(new THREE.Mesh(sheetGeo, sheetMat));
  animated.push((t) => {
    const bar = Math.floor(t * 2.1 / 16) % 2; // every 16 beats the fan drops to head height, then lifts
    fan.rotation.x = THREE.MathUtils.lerp(fan.rotation.x, bar ? 0.06 : -0.02, 0.02) + Math.sin(t * 0.7) * 0.004;
    fan.rotation.y = Math.sin(t * 0.25) * 0.25;
    fan.visible = ((t * 2.1) % 32) < 24; // rests for 8 beats in 32
    // From above, hair-thin lines alias into dashes on the floor: fade them in the overview.
    lineMat.opacity += ((view.mode === "overview" ? 0.12 : 1) - lineMat.opacity) * 0.08;
    sheetMat.uniforms.uGain.value = (view.mode === "overview" ? 0.3 : 1) * 0.08 + 0.1 * Math.pow(1 - ((t * 2.1) % 1), 3);
  });
}

function areaOf(z) { const a = z.area; return { ...a, w: a.x1 - a.x0, d: a.z1 - a.z0, cx: (a.x0 + a.x1) / 2, cz: (a.z0 + a.z1) / 2 }; }

function buildZones(p) {
  for (const z of p.zones) {
    const a = areaOf(z), y = z.elevation || 0, color = new THREE.Color(z.color);
    const g = new THREE.Group(); g.userData.zone = z;
    if (y > 0) { // raised deck: platform, stairs, glass rail
      const plat = new THREE.Mesh(new THREE.BoxGeometry(a.w, y, a.d), mat.deck); plat.position.set(a.cx, y / 2, a.cz); g.add(plat);
      const glass = new THREE.Mesh(new THREE.PlaneGeometry(a.w, 1.1), new THREE.MeshPhysicalMaterial({ color: "#9fb4c8", transparent: true, opacity: 0.12, roughness: 0.05, metalness: 0, side: THREE.DoubleSide }));
      glass.position.set(a.cx, y + 0.55, a.z0); g.add(glass);
      const rail = new THREE.Mesh(new THREE.BoxGeometry(a.w, 0.04, 0.04), emissive(color, 0.9)); rail.position.set(a.cx, y + 1.1, a.z0); g.add(rail);
      for (let s = 0; s < 6; s++) {
        const step = new THREE.Mesh(new THREE.BoxGeometry(1.6, y * (s + 1) / 6, 0.45), mat.deck);
        step.position.set(a.x1 + 0.8, y * (s + 1) / 12, a.z1 - 0.3 - (5 - s) * 0.45); g.add(step);
      }
    }
    // Floor tint and a glowing outline.
    const fillMat = new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.07, depthWrite: false, toneMapped: false });
    const fill = new THREE.Mesh(new THREE.PlaneGeometry(a.w, a.d), fillMat);
    fill.rotation.x = -Math.PI / 2; fill.position.set(a.cx, y + 0.02, a.cz); g.add(fill);
    fill.userData.zone = z; zoneMeshes.push(fill);
    const edgeMat = emissive(color, 2.0);
    const t = 0.09;
    for (const [w, d, ox, oz] of [[a.w, t, 0, -a.d / 2], [a.w, t, 0, a.d / 2], [t, a.d, -a.w / 2, 0], [t, a.d, a.w / 2, 0]]) {
      const e = new THREE.Mesh(new THREE.BoxGeometry(w, 0.03, d), edgeMat); e.position.set(a.cx + ox, y + 0.03, a.cz + oz); g.add(e);
    }
    const o = offers[z.id];
    // No prices at all means the editor's preview: show each zone's capacity instead of "Sold out".
    const second = o ? o.price : Object.keys(offers).length ? "Sold out" : `${z.capacity} people`;
    const label = sprite([title(z.name || z.id), second], z.color, 2.3);
    label.position.set(a.cx, y + 3.2, a.cz); g.add(label);
    label.userData.zone = z; zoneMeshes.push(label);
    g.userData = { zone: z, fillMat, edgeMat, label, base: color.clone() };
    zoneById[z.id] = g;
    room.add(g);
  }
  if (heldZone && zoneById[heldZone]) { // "your spot" pin
    const a = areaOf(zoneById[heldZone].userData.zone);
    const pin = sprite(["You", null], "#F5F2EA", 1.1); pin.position.set(a.cx, (zoneById[heldZone].userData.zone.elevation || 0) + 4.8, a.cz); room.add(pin);
  }
}

function buildLandmarks(p) {
  for (const m of p.landmarks || []) {
    const kind = m.label.toUpperCase();
    const g = new THREE.Group(); g.position.set(m.x, 0, m.z);
    if (kind.includes("BAR")) {
      const counter = new THREE.Mesh(new THREE.BoxGeometry(1.2, 1.1, 7), mat.black); counter.position.y = 0.55; g.add(counter);
      const strip = new THREE.Mesh(new THREE.BoxGeometry(0.04, 0.04, 7), emissive("#FFB347", 2.4)); strip.position.set(0.62, 1.05, 0); g.add(strip);
      const shelf = new THREE.Mesh(new THREE.BoxGeometry(0.4, 2, 6), emissive("#FFB347", 0.35)); shelf.position.set(-1.0, 2.0, 0); g.add(shelf);
    } else if (kind.includes("EXIT")) {
      const sign = new THREE.Mesh(new THREE.BoxGeometry(1.4, 0.5, 0.08), emissive("#21D07A", 2)); sign.position.y = 3.2; g.add(sign);
    } else {
      const post = new THREE.Mesh(new THREE.BoxGeometry(0.9, 2.2, 0.9), mat.black); post.position.y = 1.1; g.add(post);
      const c = kind.includes("MEDIC") ? "#F5F2EA" : "#5CE1E6";
      const cap = new THREE.Mesh(new THREE.BoxGeometry(0.92, 0.12, 0.92), emissive(c, 0.9)); cap.position.y = 2.26; g.add(cap);
    }
    const label = sprite([title(m.label), null], "#C4BDAC", 1.4); label.position.y = 4.2; g.add(label);
    room.add(g);
  }
}

// ───────────── crowd ─────────────

function personGeometry(h = 1.0) {
  const body = new THREE.CapsuleGeometry(0.2 * h, 0.75 * h, 3, 8); body.translate(0, 0.6 * h, 0);
  const head = new THREE.SphereGeometry(0.13 * h, 8, 6); head.translate(0, 1.42 * h, 0);
  return mergeGeometries([body, head]);
}
function person(h) { return new THREE.Mesh(personGeometry(h * 1.12), mat.person); }

function buildCrowd(p) {
  let rnd = 7; const rand = () => ((rnd = (rnd * 16807) % 2147483647) / 2147483647);
  const spots = [];
  for (const z of p.zones) {
    const a = areaOf(z), n = Math.min(700, Math.floor(a.w * a.d * (z.crowd_density || 1.5) * 0.55));
    for (let i = 0; i < n; i++) spots.push({ x: a.x0 + 0.4 + rand() * (a.w - 0.8), z: a.z0 + 0.3 + rand() * (a.d - 0.6), y: z.elevation || 0, ph: rand() * 6.28, h: 0.92 + rand() * 0.16, arms: rand() < 0.18 });
  }
  const geo = personGeometry(1.12);
  const mesh = new THREE.InstancedMesh(geo, mat.person, spots.length);
  mesh.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
  // Arms up: a thin raised bar per hyped raver.
  const armSpots = spots.filter((s) => s.arms);
  const armGeo = new THREE.CapsuleGeometry(0.045, 0.5, 2, 4); armGeo.translate(0, 1.72, 0);
  const arms = new THREE.InstancedMesh(mergeGeometries([armGeo.clone().translate(-0.22, 0, 0).rotateZ(0.12), armGeo.clone().translate(0.22, 0, 0).rotateZ(-0.12)]), mat.person, armSpots.length);
  const m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), s3 = new THREE.Vector3(), v3 = new THREE.Vector3();
  const place = (t) => {
    const kick = Math.pow(1 - ((t * 2.1) % 1), 4);
    spots.forEach((s, i) => {
      if (s.hidden) { mesh.setMatrixAt(i, m4.makeScale(0, 0, 0)); return; }
      const bob = reduced ? 0 : Math.abs(Math.sin(t * Math.PI * 2.1 + s.ph * 0.3)) * 0.09 + kick * 0.03;
      v3.set(s.x, s.y + bob, s.z); s3.set(1, s.h, 1); q.setFromAxisAngle(THREE.Object3D.DEFAULT_UP, s.ph);
      mesh.setMatrixAt(i, m4.compose(v3, q, s3));
    });
    armSpots.forEach((s, i) => {
      if (s.hidden) { arms.setMatrixAt(i, m4.makeScale(0, 0, 0)); return; }
      const bob = reduced ? 0 : Math.abs(Math.sin(t * Math.PI * 2.1 + s.ph * 0.3)) * 0.09;
      v3.set(s.x, s.y + bob, s.z); s3.set(1, s.h, 1); q.setFromAxisAngle(THREE.Object3D.DEFAULT_UP, s.ph);
      arms.setMatrixAt(i, m4.compose(v3, q, s3));
    });
    mesh.instanceMatrix.needsUpdate = true; arms.instanceMatrix.needsUpdate = true;
  };
  place(0);
  room.add(mesh, arms);
  crowd = { mesh, spots };
  animated.push((t) => place(t));
}

// ───────────── camera: overview orbit and zone views ─────────────

const view = { mode: "overview", zone: null, az: 0.32, el: 0.68, dist: 50, yaw: 0, pitch: 0, fov: 50, eye: new THREE.Vector3() };
const camPos = new THREE.Vector3(), camTgt = new THREE.Vector3();
let flight = null; // { fromP, fromT, toP, toT, t0, dur }

function overviewPose(pos, tgt) {
  const p = plan, c = new THREE.Vector3((p.min_x + p.max_x) / 2, 0, (p.min_z + p.max_z) / 2 + 2);
  pos.set(c.x + Math.sin(view.az) * Math.cos(view.el) * view.dist, Math.sin(view.el) * view.dist, c.z + Math.cos(view.az) * Math.cos(view.el) * view.dist);
  tgt.copy(c);
}
function zonePose(pos, tgt) {
  pos.copy(view.eye);
  const st = plan.stage, look = new THREE.Vector3((st.x0 + st.x1) / 2, 4.2, st.z1 - 1).sub(pos);
  const r = look.length();
  const baseYaw = Math.atan2(look.x, -look.z), basePitch = Math.asin(look.y / r);
  const yaw = baseYaw + view.yaw, pitch = basePitch + view.pitch;
  tgt.set(pos.x + Math.sin(yaw) * Math.cos(pitch) * 10, pos.y + Math.sin(pitch) * 10, pos.z - Math.cos(yaw) * Math.cos(pitch) * 10);
}
function pose(pos, tgt) { view.mode === "overview" ? overviewPose(pos, tgt) : zonePose(pos, tgt); }

function flyTo(mode, zoneId, standAt) {
  const fromP = camera.position.clone(), fromT = camTgt.clone();
  view.mode = mode; view.zone = zoneId; view.yaw = 0; view.pitch = 0;
  if (mode === "zone") {
    const z = zoneById[zoneId].userData.zone, a = areaOf(z);
    view.eye.set(standAt ? standAt.x : a.cx, (z.elevation || 0) + 2.3, standAt ? standAt.z : a.z1 - 0.8);
  }
  if (crowd) for (const s of crowd.spots) s.hidden = mode === "zone" && Math.hypot(s.x - view.eye.x, s.z - view.eye.z) < 1.6 && Math.abs(s.y - (view.eye.y - 2.3)) < 0.5;
  const toP = new THREE.Vector3(), toT = new THREE.Vector3(); pose(toP, toT);
  flight = reduced ? null : { fromP, fromT, toP, toT, t0: performance.now(), dur: standAt ? 700 : 1500 };
  updateHud();
  highlight();
  window.RaversBridge?.onZone?.(mode === "zone" ? zoneId : "");
}

function highlight() {
  for (const id in zoneById) {
    const u = zoneById[id].userData, on = view.mode === "zone" && view.zone === id, any = view.mode === "zone";
    u.fillMat.opacity = on ? 0.02 : any ? 0.05 : 0.09;
    // Standing in a zone, labels would sit in front of the stage: hide them; zones stay tappable by their floor.
    u.label.visible = !any;
    // Your own zone's outline is right under the camera: dim it so it doesn't glare.
    u.edgeMat.color.copy(u.base).multiplyScalar(on ? 0.35 : 2.0);
  }
}

function updateHud() {
  if (view.mode === "zone") {
    const z = zoneById[view.zone].userData.zone, o = offers[z.id];
    titleEl.textContent = `View from ${title(z.name)}${o ? " · " + o.price : ""}`;
    backEl.classList.add("on");
    hintEl.textContent = "Drag to look around · tap your zone's floor to move";
  } else {
    titleEl.textContent = theme.title;
    backEl.classList.remove("on");
    hintEl.textContent = "Tap a zone to stand there · drag to turn the room";
  }
}

// ───────────── input ─────────────

const pointers = new Map();
let down = null, pinch0 = 0;
canvas.addEventListener("pointerdown", (e) => {
  canvas.setPointerCapture(e.pointerId);
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  if (pointers.size === 1) down = { x: e.clientX, y: e.clientY, t: performance.now(), moved: false };
  if (pointers.size === 2) { const [a, b] = [...pointers.values()]; pinch0 = Math.hypot(a.x - b.x, a.y - b.y); down = null; }
});
canvas.addEventListener("pointermove", (e) => {
  const prev = pointers.get(e.pointerId); if (!prev) return;
  const dx = e.clientX - prev.x, dy = e.clientY - prev.y;
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  if (pointers.size === 2) {
    const [a, b] = [...pointers.values()], d = Math.hypot(a.x - b.x, a.y - b.y);
    if (pinch0) {
      const k = pinch0 / d;
      if (view.mode === "overview") view.dist = clamp(view.dist * k, 26, 80);
      else view.fov = clamp(view.fov * k, 22, 60);
    }
    pinch0 = d; flight = null; return;
  }
  if (down && Math.hypot(e.clientX - down.x, e.clientY - down.y) > 8) down.moved = true;
  if (!down?.moved) return;
  flight = null;
  const h = canvas.clientHeight;
  if (view.mode === "overview") { view.az = clamp(view.az - dx / h * 2.2, -1.2, 1.2); view.el = clamp(view.el + dy / h * 1.4, 0.28, 1.25); }
  else { view.yaw = clamp(view.yaw - dx / h * 1.3, -1.1, 1.1); view.pitch = clamp(view.pitch + dy / h * 0.9, -0.35, 0.4); }
});
const up = (e) => {
  pointers.delete(e.pointerId);
  if (pointers.size < 2) pinch0 = 0;
  if (down && !down.moved && performance.now() - down.t < 450) tap(e.clientX, e.clientY);
  if (pointers.size === 0) down = null;
};
canvas.addEventListener("pointerup", up);
canvas.addEventListener("pointercancel", (e) => { pointers.delete(e.pointerId); down = null; });
backEl.addEventListener("click", () => flyTo("overview"));

const ray = new THREE.Raycaster(), ndc = new THREE.Vector2();
function tap(x, y) {
  const r = canvas.getBoundingClientRect();
  ndc.set(((x - r.left) / r.width) * 2 - 1, -((y - r.top) / r.height) * 2 + 1);
  ray.setFromCamera(ndc, camera);
  const hit = ray.intersectObjects(zoneMeshes.filter((o) => o.visible), false)[0];
  if (!hit) return;
  const id = hit.object.userData.zone.id;
  if (view.mode === "zone" && view.zone === id && !hit.object.isSprite) flyTo("zone", id, hit.point); // move within your zone
  else flyTo("zone", id);
}

// ───────────── loop ─────────────

function clamp(v, a, b) { return Math.max(a, Math.min(b, v)); }
function title(n) { return (/[a-z]/.test(n) ? n : n.charAt(0) + n.slice(1).toLowerCase()).replace(/\bvip\b/i, "VIP"); }
const ease = (t) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);

let sizeW = 0, sizeH = 0;
function resize() {
  const w = canvas.clientWidth, h = canvas.clientHeight;
  // The app lays the page out after the scene loads: a 0×0 canvas makes incomplete render targets.
  if (!w || !h || (w === sizeW && h === sizeH)) return;
  sizeW = w; sizeH = h;
  renderer.setSize(w, h, false); composer.setSize(w, h);
  bloom.resolution.set(w / 2, h / 2);
  camera.aspect = w / h; camera.updateProjectionMatrix();
}
addEventListener("resize", resize);
new ResizeObserver(resize).observe(canvas);

const clock = new THREE.Clock();
let paused = false;
function frame() {
  requestAnimationFrame(frame);
  if (paused) return;
  if (!sizeW) { resize(); if (!sizeW) return; }
  const t = reduced ? 1.3 : clock.getElapsedTime();
  for (const f of animated) f(t);
  pose(camPos, camTgt);
  if (flight) {
    const k = clamp((performance.now() - flight.t0) / flight.dur, 0, 1), e = ease(k);
    camera.position.lerpVectors(flight.fromP, camPos, e);
    camera.position.y += Math.sin(Math.PI * e) * (view.mode === "zone" ? 6 : 2); // swoop
    camTgt.lerpVectors(flight.fromT, camTgt, e);
    if (k >= 1) flight = null;
  } else camera.position.copy(camPos);
  const fov = view.mode === "zone" ? view.fov : 50;
  if (Math.abs(camera.fov - fov) > 0.01) { camera.fov += (fov - camera.fov) * 0.2; camera.updateProjectionMatrix(); }
  camera.lookAt(camTgt);
  composer.render();
}

// ───────────── bridge ─────────────

window.RaversVenue = {
  /** planJson: the app's VenuePlan JSON. offersJson: {zoneId: {price, left}}. */
  load(planJson, offersJson, held, selected, themeJson) {
    const th = typeof themeJson === "string" ? JSON.parse(themeJson) : themeJson;
    theme = th ? { ...THEMES.default, ...(THEMES[th.id] || {}), ...th } : THEMES.default;
    plan = typeof planJson === "string" ? JSON.parse(planJson) : planJson;
    offers = (typeof offersJson === "string" ? JSON.parse(offersJson) : offersJson) || {};
    heldZone = held || null;
    build();
    view.mode = "overview"; flight = null;
    if (selected && zoneById[selected]) flyTo("zone", selected); else { updateHud(); highlight(); }
  },
  select(id) { if (zoneById[id]) flyTo("zone", id); else flyTo("overview"); },
  pause(p) { paused = !!p; },
  debug() { return { view: { ...view, eye: view.eye.toArray() }, cam: camera.position.toArray(), tgt: camTgt.toArray(), stage: plan.stage, zones: plan.zones.map((z) => [z.id, z.area, z.elevation]), size: [sizeW, sizeH], flight: !!flight }; },
};

resize();
build(); updateHud(); highlight();
pose(camPos, camTgt); camera.position.copy(camPos);
frame();
window.RaversBridge?.onReady?.();
