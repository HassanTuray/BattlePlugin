// Writes the Kaleidoscope resource pack folder: the sun and the moon of the domain. Needs only node.
// Each is a ball of little cubes, one block across, that the plugin scales up. They are drawn by a heart_of_the_sea
// with custom model data 7001 (sun) or 7002 (moon); an ordinary heart of the sea looks as it always did.
// Usage (from the project folder):
//   node models/tools/make_kaleidoscope_pack.js resourcepack/kaleidoscope
//   node models/tools/zip_pack.js resourcepack/kaleidoscope resourcepack/Kaleidoscope.zip
const zlib = require('zlib'), fs = require('fs'), path = require('path');

const out = process.argv[2];
if (!out) { console.error('usage: node make_kaleidoscope_pack.js <pack folder>'); process.exit(1); }

function write(name, data) {
  const file = path.join(out, name);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, data);
}

// ---- png ----

function crcTable() { const t = []; for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; }
const T = crcTable();
function crc(buf) { let c = 0xffffffff; for (const b of buf) c = T[(c ^ b) & 255] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }
function chunk(type, data) { const l = Buffer.alloc(4); l.writeUInt32BE(data.length); const td = Buffer.concat([Buffer.from(type), data]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([l, td, c]); }
function png(size, px) { // px(x, y) -> [r, g, b]
  const raw = Buffer.alloc((size * 4 + 1) * size);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    const p = px(x, y), at = y * (size * 4 + 1) + 1 + x * 4;
    raw[at] = p[0]; raw[at + 1] = p[1]; raw[at + 2] = p[2]; raw[at + 3] = 255;
  }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(size, 0); ihdr.writeUInt32BE(size, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// ---- textures ----

// repeatable noise, so the pack (and its hash) is the same every time it is made
function hash(x, y, seed) { let h = (x * 374761393 + y * 668265263 + seed * 1442695041) >>> 0; h = Math.imul(h ^ (h >>> 13), 1274126177) >>> 0; return ((h ^ (h >>> 16)) >>> 0) / 4294967295; }
function smooth(x, y, cell, seed) {
  const gx = Math.floor(x / cell), gy = Math.floor(y / cell), fx = x / cell - gx, fy = y / cell - gy;
  const ease = (t) => t * t * (3 - 2 * t), mix = (a, b, t) => a + (b - a) * t;
  return mix(mix(hash(gx, gy, seed), hash(gx + 1, gy, seed), ease(fx)), mix(hash(gx, gy + 1, seed), hash(gx + 1, gy + 1, seed), ease(fx)), ease(fy));
}
const blend = (a, b, t) => a.map((v, i) => Math.round(v + (b[i] - v) * Math.max(0, Math.min(1, t))));

const SIZE = 64;
const sun = png(SIZE, (x, y) => {
  const heat = smooth(x, y, 12, 1) * 0.55 + smooth(x, y, 5, 2) * 0.3 + hash(x >> 1, y >> 1, 3) * 0.15;
  return heat < 0.5 ? blend([235, 110, 10], [255, 190, 30], (heat - 0.25) * 4) : blend([255, 190, 30], [255, 250, 190], (heat - 0.5) * 3.5);
});

const CRATERS = [[14, 16, 9], [44, 12, 5], [38, 38, 11], [12, 46, 6], [54, 50, 7], [26, 56, 4], [55, 27, 4], [27, 29, 3]];
const moon = png(SIZE, (x, y) => {
  const rock = smooth(x, y, 14, 4) * 0.6 + smooth(x, y, 5, 5) * 0.25 + hash(x >> 1, y >> 1, 6) * 0.15;
  let colour = blend([150, 156, 175], [232, 236, 245], (rock - 0.25) * 2);
  for (const [cx, cy, r] of CRATERS) {
    const d = Math.hypot(x - cx, y - cy);
    if (d <= r - 1.5) colour = blend(colour, [112, 118, 142], 0.65);
    else if (d <= r) colour = blend(colour, [250, 252, 255], 0.6);
  }
  return colour;
});

// ---- the ball ----

const R = 8;
const solid = (p) => p.every((v) => v >= 0 && v < 2 * R) && p.reduce((s, v) => s + (v + 0.5 - R) ** 2, 0) <= R * R;

// every face of a little cube that is on the outside, joined into as few flat rectangles as is easy
function elements(shade) {
  const faces = [['west', 0, -1], ['east', 0, 1], ['down', 1, -1], ['up', 1, 1], ['north', 2, -1], ['south', 2, 1]];
  const result = [];
  for (const [face, axis, side] of faces) {
    const [a, b] = [0, 1, 2].filter((i) => i !== axis);
    for (let layer = 0; layer < 2 * R; layer++) {
      const open = new Set();
      for (let i = 0; i < 2 * R; i++) for (let j = 0; j < 2 * R; j++) {
        const p = [0, 0, 0]; p[axis] = layer; p[a] = i; p[b] = j;
        const next = p.slice(); next[axis] += side;
        if (solid(p) && !solid(next)) open.add(i + ',' + j);
      }
      for (let i = 0; i < 2 * R; i++) for (let j = 0; j < 2 * R; j++) {
        if (!open.has(i + ',' + j)) continue;
        let w = 1; while (open.has((i + w) + ',' + j)) w++;
        let h = 1; while ([...Array(w).keys()].every((k) => open.has((i + k) + ',' + (j + h)))) h++;
        for (let k = 0; k < w; k++) for (let l = 0; l < h; l++) open.delete((i + k) + ',' + (j + l));
        const from = [0, 0, 0], to = [0, 0, 0];
        from[axis] = layer; to[axis] = layer + 1; from[a] = i; to[a] = i + w; from[b] = j; to[b] = j + h;
        const [x0, y0, z0] = from, [x1, y1, z1] = to;
        const uv = { north: [16 - x1, 16 - y1, 16 - x0, 16 - y0], south: [x0, 16 - y1, x1, 16 - y0],
          west: [z0, 16 - y1, z1, 16 - y0], east: [16 - z1, 16 - y1, 16 - z0, 16 - y0],
          up: [x0, z0, x1, z1], down: [x0, 16 - z1, x1, 16 - z0] }[face];
        const element = { from, to, faces: { [face]: { uv, texture: '#0' } } };
        if (!shade) { element.shade = false; element.light_emission = 15; }
        result.push(element);
      }
    }
  }
  return result;
}

const model = (name, shade) => JSON.stringify({ textures: { 0: 'battleplugin:item/' + name, particle: 'battleplugin:item/' + name }, elements: elements(shade) });
const vanilla = { type: 'minecraft:model', model: 'minecraft:item/heart_of_the_sea' };
const ours = (name) => ({ type: 'minecraft:model', model: 'battleplugin:item/' + name });

write('pack.mcmeta', JSON.stringify({ pack: { pack_format: 64, description: 'Kaleidoscope sun and moon' } }));
write('assets/minecraft/items/heart_of_the_sea.json', JSON.stringify({
  model: { type: 'minecraft:range_dispatch', property: 'minecraft:custom_model_data', index: 0,
    entries: [{ threshold: 7001, model: ours('sun') }, { threshold: 7002, model: ours('moon') }, { threshold: 7003, model: vanilla }],
    fallback: vanilla }
}));
write('assets/battleplugin/textures/item/sun.png', sun);
write('assets/battleplugin/textures/item/moon.png', moon);
write('assets/battleplugin/models/item/sun.json', model('sun', false));
write('assets/battleplugin/models/item/moon.json', model('moon', true));
console.log('wrote ' + out);
