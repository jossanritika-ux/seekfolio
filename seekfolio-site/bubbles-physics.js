// Circle physics for the "Popping up now" bubble prototype: pure functions, no DOM, so
// tools/bubbles-physics.test.mjs can load this file directly (same rule as job-fields.js).
// Bodies behave like molecules of a liquid in a box: they collide, lose a little energy on
// every bounce, drift upward, and get pushed around by the pointer.

export const FIXED_DT = 1 / 120; // seconds per physics step
export const MAX_ACCUM = 0.25; // a long pause (tab switch, breakpoint) is dropped, not replayed

const DEFAULTS = {
  restitution: 0.7, // 0.6–0.8 reads as "liquid-ish" rather than rubbery or dead
  damping: 0.6, // velocity lost per second, applied exponentially
  buoyancy: 90, // upward acceleration (px/s²); y grows downward, so this is negative y
  gravity: 34, // a little weight back, so the pile settles instead of welding to the ceiling
  wobble: 150, // extra shove given to a "crawling" bubble
  pointerRadius: 110,
  pointerStrength: 2600,
  iterations: 4, // positional-correction passes per step
};

// A grid cell a bit larger than the biggest body keeps the broadphase to 9 cells per body.
export function createWorld(opts = {}) {
  const o = { ...DEFAULTS, ...opts };
  return {
    width: o.width || 800,
    height: o.height || 500,
    bodies: [],
    time: 0,
    accumulator: 0,
    pointer: { x: 0, y: 0, active: false },
    opts: o,
  };
}

export function addBody(world, body) {
  const b = {
    id: body.id,
    company: body.company || "",
    count: body.count || 0,
    state: body.state || "idle",
    x: body.x ?? world.width / 2,
    y: body.y ?? world.height / 2,
    vx: body.vx ?? 0,
    vy: body.vy ?? 0,
    r: body.r ?? 24,
    phase: body.phase ?? Math.random() * Math.PI * 2,
  };
  b.mass = Math.PI * b.r * b.r * 0.001; // area-proportional, so a big bubble shoves a small one
  world.bodies.push(b);
  return b;
}

// Radius encodes new-job count. sqrt keeps area roughly proportional while the clamp stops
// one big employer from filling the container.
export function radiusFor(count, { min = 18, max = 46, maxCount = 20 } = {}) {
  const n = Math.max(0, Number(count) || 0);
  const t = Math.min(1, Math.sqrt(n / Math.max(1, maxCount)));
  return min + (max - min) * t;
}

export function applyImpulse(body, ix, iy) {
  body.vx += ix;
  body.vy += iy;
  return body;
}

// "done" bubbles enter from under the floor and push the settled ones aside on the way up.
export function releaseFromBottom(world, body, speed = 520) {
  body.y = world.height + body.r;
  body.x = body.r + Math.random() * Math.max(1, world.width - 2 * body.r);
  body.vx = (Math.random() - 0.5) * 60;
  body.vy = -speed;
  return body;
}

function buildGrid(world) {
  let biggest = 1;
  for (const b of world.bodies) if (b.r > biggest) biggest = b.r;
  const size = biggest * 2.2;
  const cells = new Map();
  for (let i = 0; i < world.bodies.length; i++) {
    const b = world.bodies[i];
    const key = `${Math.floor(b.x / size)},${Math.floor(b.y / size)}`;
    const cell = cells.get(key);
    if (cell) cell.push(i);
    else cells.set(key, [i]);
  }
  return { size, cells };
}

// Each pair is visited once: a cell only looks at itself and the four neighbours after it.
const NEIGHBOURS = [[0, 0], [1, 0], [-1, 1], [0, 1], [1, 1]];

export function pairs(world) {
  const { size, cells } = buildGrid(world);
  const out = [];
  for (const [key, cell] of cells) {
    const [cx, cy] = key.split(",").map(Number);
    for (const [dx, dy] of NEIGHBOURS) {
      const other = dx === 0 && dy === 0 ? cell : cells.get(`${cx + dx},${cy + dy}`);
      if (!other) continue;
      for (let a = 0; a < cell.length; a++) {
        const from = other === cell ? a + 1 : 0;
        for (let b = from; b < other.length; b++) out.push([cell[a], other[b]]);
      }
    }
  }
  return { size, list: out };
}

function resolvePair(world, a, b, correctOnly) {
  const dx = b.x - a.x, dy = b.y - a.y;
  const min = a.r + b.r;
  let d2 = dx * dx + dy * dy;
  if (d2 >= min * min) return;
  let d = Math.sqrt(d2);
  let nx = 1, ny = 0;
  if (d > 1e-6) { nx = dx / d; ny = dy / d; } else { d = 0.001; ny = -1; nx = 0; } // exactly stacked: separate upward
  const overlap = min - d;
  const total = a.mass + b.mass;
  const ka = b.mass / total, kb = a.mass / total;

  // Positional correction first: keeping a slop stops the pile from jittering forever.
  const slop = 0.01;
  const push = Math.max(overlap - slop, 0) * 0.9;
  a.x -= nx * push * ka; a.y -= ny * push * ka;
  b.x += nx * push * kb; b.y += ny * push * kb;
  if (correctOnly) return;

  const rvx = b.vx - a.vx, rvy = b.vy - a.vy;
  const along = rvx * nx + rvy * ny;
  if (along > 0) return; // already separating
  const j = (-(1 + world.opts.restitution) * along) / (1 / a.mass + 1 / b.mass);
  a.vx -= (j * nx) / a.mass; a.vy -= (j * ny) / a.mass;
  b.vx += (j * nx) / b.mass; b.vy += (j * ny) / b.mass;
}

function walls(world, b) {
  const e = world.opts.restitution;
  if (b.x < b.r) { b.x = b.r; if (b.vx < 0) b.vx = -b.vx * e; }
  else if (b.x > world.width - b.r) { b.x = world.width - b.r; if (b.vx > 0) b.vx = -b.vx * e; }
  if (b.y < b.r) { b.y = b.r; if (b.vy < 0) b.vy = -b.vy * e; }
  else if (b.y > world.height - b.r) { b.y = world.height - b.r; if (b.vy > 0) b.vy = -b.vy * e; }
}

// One fixed step. dt is seconds; callers should pass FIXED_DT.
export function step(world, dt = FIXED_DT) {
  const o = world.opts;
  world.time += dt;
  const decay = Math.exp(-o.damping * dt);

  for (const b of world.bodies) {
    const light = b.state === "queued" ? 0.5 : 1; // a queued bubble barely stirs
    let ax = 0, ay = (o.gravity - o.buoyancy) * light;
    if (b.state === "crawling") {
      ax += Math.cos(world.time * 7 + b.phase) * o.wobble;
      ay += Math.sin(world.time * 9 + b.phase) * o.wobble * 0.5;
    }
    if (world.pointer.active) {
      const dx = b.x - world.pointer.x, dy = b.y - world.pointer.y;
      const d = Math.hypot(dx, dy);
      const reach = o.pointerRadius + b.r;
      if (d < reach && d > 1e-6) {
        const falloff = 1 - d / reach;
        ax += (dx / d) * o.pointerStrength * falloff;
        ay += (dy / d) * o.pointerStrength * falloff;
      }
    }
    b.vx = (b.vx + ax * dt) * decay;
    b.vy = (b.vy + ay * dt) * decay;
    b.x += b.vx * dt;
    b.y += b.vy * dt;
  }

  const { list } = pairs(world);
  for (let i = 0; i < o.iterations; i++) {
    for (const [ia, ib] of list) resolvePair(world, world.bodies[ia], world.bodies[ib], i > 0);
    for (const b of world.bodies) walls(world, b);
  }
  return world;
}

// Fixed timestep with an accumulator: a long frame is clamped so it can never spiral into
// hundreds of catch-up steps. Returns how many steps ran.
export function advance(world, frameMs, dt = FIXED_DT) {
  world.accumulator = Math.min(world.accumulator + Math.max(0, frameMs) / 1000, MAX_ACCUM);
  let steps = 0;
  while (world.accumulator >= dt) {
    step(world, dt);
    world.accumulator -= dt;
    steps++;
  }
  return steps;
}

// prefers-reduced-motion: a still, tidy grid instead of a simulation. Every circle returned
// is fully inside the container, so nothing can be clipped.
export function reducedMotionLayout(bodies, width, height, gap = 10) {
  const n = bodies.length;
  if (!n) return [];
  const cols = Math.max(1, Math.min(n, Math.ceil(Math.sqrt((n * width) / Math.max(1, height)))));
  const rows = Math.ceil(n / cols);
  const cw = width / cols, ch = height / rows;
  const half = Math.min(cw, ch) / 2;
  const r = Math.max(1, half - Math.min(gap, half - 1));
  return bodies.map((b, i) => ({
    id: b.id,
    company: b.company,
    count: b.count,
    state: b.state,
    r,
    x: (i % cols) * cw + cw / 2,
    y: Math.floor(i / cols) * ch + ch / 2,
  }));
}

// Largest overlap between any two bodies, in px. 0 means the pile has settled cleanly.
export function maxOverlap(world) {
  let worst = 0;
  const bs = world.bodies;
  for (let i = 0; i < bs.length; i++) {
    for (let k = i + 1; k < bs.length; k++) {
      const o = bs[i].r + bs[k].r - Math.hypot(bs[k].x - bs[i].x, bs[k].y - bs[i].y);
      if (o > worst) worst = o;
    }
  }
  return worst;
}

export function outsideWalls(world) {
  return world.bodies.filter(
    (b) => b.x < b.r - 0.5 || b.x > world.width - b.r + 0.5 || b.y < b.r - 0.5 || b.y > world.height - b.r + 0.5,
  );
}
