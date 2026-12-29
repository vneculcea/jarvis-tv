// A sample house in feet: a wide modern one with flat roofs, big windows and a pool. x to the right, y up, z toward the street.
// Prints app/res/raw/house.txt:   node tools/house.js > app/res/raw/house.txt
// Keep the garage opening where it is (x 10.8 to 26.8, 7 high, at z 0) and its wall first: the app draws the door there.
const F = [], e = .08, g0 = 10.8, g1 = 26.8, GX0 = 8.8, GX1 = 28.8, GH = 10, GB = -24;
const f = (p, l = [], c = 0, k = .8) => F.push({ p, l, c, k });
const R = (x0, y0, x1, y1, z) => [[x0, y0, z], [x1, y0, z], [x1, y1, z], [x0, y1, z]];
const S = (x, z0, y0, z1, y1) => [[x, y0, z0], [x, y0, z1], [x, y1, z1], [x, y1, z0]];
const T = (x0, z0, x1, z1, y) => [[x0, y, z0], [x1, y, z0], [x1, y, z1], [x0, y, z1]];
const loop = (p, c) => p.map((a, i) => [a, p[(i + 1) % p.length], c]);
// Line kinds: 0 trim, 1 window, 2 accent, 3 faint, 9 a pane that can light up.
const glass = (p, n) => { const m = (a, b, u) => a.map((v, i) => v + (b[i] - v) * u), o = [[p, [], 9], ...loop(p, 1)]; for (let i = 1; i < n; i++) o.push([m(p[0], p[1], i / n), m(p[3], p[2], i / n), 1]); return o; };
const slats = (x0, x1, y0, y1, z, d) => { const o = []; for (let x = x0 + d; x < x1; x += d) o.push([[x, y0, z], [x, y1, z], 3]); return o; };
// A flat roof: a slab that reaches past the walls.
const slab = (x0, z0, x1, z1, y, h = .9) => { f(T(x0, z0, x1, z1, y + h), [], 1, 1); f(R(x0, y, x1, y + h, z0), [], 1, 1); f(R(x0, y, x1, y + h, z1), [], 1, 1); f(S(x0, z0, y, z1, y + h), [], 1, 1); f(S(x1, z0, y, z1, y + h), [], 1, 1); };
// the garage front, with its opening
f([[GX0, 0, 0], [g0, 0, 0], [g0, 7, 0], [g1, 7, 0], [g1, 0, 0], [GX1, 0, 0], [GX1, GH, 0], [GX0, GH, 0]],
  [[[g0, 0, e], [g0, 7, e], 2], [[g0, 7, e], [g1, 7, e], 2], [[g1, 7, e], [g1, 0, e], 2], ...slats(GX0, GX1, 7.6, GH, e, 1)]);
f(S(GX0, 0, 0, GB, GH)); f(S(GX1, 0, 0, GB, GH), glass(S(GX1 + e, -6, 6.4, -18, 8.8), 4)); f(R(GX0, 0, GX1, GH, GB), glass(R(12, 5.4, 25, 8.4, GB - e), 5));
slab(GX0 - 1, 2.5, GX1 + 2, GB - 1, GH);
// the living room: one floor, glass from end to end
const LX = -18, LZ = -9, LB = -34;
f(R(LX, 0, GX0, GH, LZ), [...glass(R(-16.5, .6, -9.5, 8.8, LZ + e), 3), ...glass(R(-8.5, .6, -1.5, 8.8, LZ + e), 3), ...loop(R(1.6, 0, 5.6, 8.4, LZ + e), 2), [[4.9, 3, LZ + e], [4.9, 5.4, LZ + e], 2], ...glass(R(6.3, 0, 7.6, 8.4, LZ + e), 1)]);
f(S(LX, LZ, 0, LB, GH), [...glass(S(LX - e, -13, .6, -21, 8.8), 3), ...glass(S(LX - e, -24, 3.4, -31, 8.8), 3)]);
f(S(GX0, GB, 0, LB, GH), glass(S(GX0 + e, -26, 2.6, -32, 8.4), 2));
f(R(LX, 0, GX0, GH, LB), [...glass(R(-16.5, .4, -5, 8.8, LB - e), 4), ...glass(R(-3, .4, 7, 8.8, LB - e), 4)]);
slab(LX - 2, LZ + 3, GX0 - 1, LB - 5, GH);
// the bedrooms: a box set across the top
const UX0 = -11, UX1 = 13, UZ = -8, UB = -30, U0 = GH + .9, U1 = 20.4;
f(R(UX0, U0, UX1, U1, UZ), [...glass(R(-9.4, 12.6, -.6, 18.8, UZ + e), 4), ...glass(R(4.6, 12.6, 11.4, 18.8, UZ + e), 3), ...slats(-.2, 4.4, U0, U1, UZ + e, .75)]);
f(S(UX0, UZ, U0, UB, U1), glass(S(UX0 - e, -12, 14.6, -26, 18.6), 5));
f(S(UX1, UZ, U0, UB, U1), glass(S(UX1 + e, -12, 14.6, -26, 18.6), 5));
f(R(UX0, U0, UX1, U1, UB), [...glass(R(-9, 12.6, 0, 18.8, UB - e), 4), ...glass(R(2.4, 12.6, 11, 18.8, UB - e), 4)]);
slab(UX0 - 2, UZ + 3, UX1 + 2, UB - 2, U1, 1);
// posts under the deep roof by the door
for (const x of [LX - 1, -9, 0]) f(R(x, 0, x + .5, GH, LZ + 2.6), [], 0, 1);
// the lot, the driveway, the path, the street, a pool and three round trees
const Y = 26, lot = [...loop([[-30, 0, 20], [38, 0, 20], [38, 0, -64], [-30, 0, -64]]), [[g0, 0, 0], [g0 - .6, 0, Y]], [[g1, 0, 0], [g1 + .6, 0, Y]], [[g0 - .3, 0, 10], [g1 + .3, 0, 10]],
  [[-34, 0, Y], [g0 - .6, 0, Y]], [[g1 + .6, 0, Y], [62, 0, Y]], [[-34, 0, 50], [62, 0, 50]]];
for (let z = -7; z < 18; z += 4) lot.push(...loop([[1.4, 0, z], [5.8, 0, z], [5.8, 0, z + 2.6], [1.4, 0, z + 2.6]]));
for (let x = -32; x < 60; x += 10) lot.push([[x, 0, 38], [x + 5, 0, 38]]);
lot.push(...loop([[-16, 0, -43], [6, 0, -43], [6, 0, -55], [-16, 0, -55]]), ...loop([[-17, 0, -42], [7, 0, -42], [7, 0, -56], [-17, 0, -56]]));
for (let x = -13; x < 5; x += 6) lot.push([[x, 0, -47], [x + 3, 0, -46.4]], [[x + 2, 0, -51], [x + 5, 0, -50.4]]);
for (const [x, z, r] of [[-25, 8, 4], [-25, -26, 5], [34, -34, 5]]) { lot.push([[x, 0, z], [x, 5, z]]); for (let k = 0; k < 3; k++) { const a = k * Math.PI / 3; for (let i = 0; i < 12; i++) { const q = j => { const b = j * Math.PI / 6; return [x + r * Math.cos(b) * Math.cos(a), 5 + r + r * Math.sin(b), z + r * Math.cos(b) * Math.sin(a)]; }; lot.push([q(i), q(i + 1)]); } } }
const n = v => (+v.toFixed(2)).toString(), o = [];
for (const q of F) { o.push(`F ${q.c} ${q.k} ` + q.p.flat().map(n).join(' ')); for (const l of q.l) o.push(l[2] === 9 ? 'W 0 ' + l[0].flat().map(n).join(' ') : `L ${l[2]} ` + l[0].concat(l[1]).map(n).join(' ')); }
for (const l of lot) o.push('G 0 ' + l[0].concat(l[1]).map(n).join(' '));
(typeof console === 'object' && typeof process === 'object' ? process.stdout.write.bind(process.stdout) : s => s)(o.join('\n') + '\n');
