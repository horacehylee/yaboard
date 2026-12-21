// Generates the YaBoard launcher icon and marketing renders from one source
// of truth: the SVG templates below. Run with:
//   npm i @resvg/resvg-js   (anywhere; then set YABOARD_ICON_TOOLS to that dir)
//   node scripts/gen-icon.mjs
// Outputs: app mipmap PNGs (square + round), marketing/icon-512.png,
// marketing/icon-play-512.png (Play Store, full-bleed square), and the
// editable marketing/icon-master.svg.

import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const toolsDir = process.env.YABOARD_ICON_TOOLS
  ? path.resolve(process.env.YABOARD_ICON_TOOLS)
  : repoRoot;
const { Resvg } = createRequire(path.join(toolsDir, "package.json"))("@resvg/resvg-js");

const defs = `
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#16234A"/>
      <stop offset="1" stop-color="#0B1220"/>
    </linearGradient>
    <radialGradient id="glow" cx="0.5" cy="0.45" r="0.6">
      <stop offset="0" stop-color="#3B6FE0" stop-opacity="0.5"/>
      <stop offset="1" stop-color="#3B6FE0" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="cap" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#5B9BFF"/>
      <stop offset="1" stop-color="#0B57D0"/>
    </linearGradient>
    <linearGradient id="sheen" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.25"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </linearGradient>
    <filter id="blur" x="-40%" y="-40%" width="180%" height="180%">
      <feGaussianBlur stdDeviation="10"/>
    </filter>
  </defs>`;

// 512x512 canvas. Keycap + Y = typing; voice arcs = offline dictation.
function art(rx) {
  return `
  <rect width="512" height="512" rx="${rx}" fill="url(#bg)"/>
  <rect width="512" height="512" rx="${rx}" fill="url(#glow)"/>
  <rect x="144" y="188" width="224" height="196" rx="48" fill="#000000" opacity="0.3" filter="url(#blur)"/>
  <rect x="144" y="170" width="224" height="200" rx="48" fill="url(#cap)"/>
  <rect x="144" y="170" width="224" height="200" rx="48" fill="url(#sheen)"/>
  <path d="M-48,-52 L-20,-52 L0,-10 L20,-52 L48,-52 L16,4 L16,52 L-16,52 L-16,4 Z"
        fill="#FFFFFF" transform="translate(256,271)"/>
  <g fill="none" stroke-linecap="round">
    <path d="M 395.3 153 A 30 30 0 0 1 395.3 199" stroke="#D6E6FF" stroke-width="14"/>
    <path d="M 408.2 137.7 A 50 50 0 0 1 408.2 214.3" stroke="#A8C7FA" stroke-width="14" opacity="0.75"/>
    <path d="M 421 122.4 A 70 70 0 0 1 421 229.6" stroke="#A8C7FA" stroke-width="14" opacity="0.45"/>
  </g>`;
}

const square = (rx) => `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">${defs}${art(rx)}</svg>`;
const round = `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">${defs}<clipPath id="r"><circle cx="256" cy="256" r="256"/></clipPath><g clip-path="url(#r)">${art(0)}</g></svg>`;

function render(svg, size, outPath) {
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  const r = new Resvg(svg, { fitTo: { mode: "width", value: size }, font: { loadSystemFonts: false } });
  fs.writeFileSync(outPath, r.render().asPng());
  console.log("wrote", outPath);
}

const master = square(112);
const play = square(0);

fs.writeFileSync(path.join(repoRoot, "marketing", "icon-master.svg"), master);

const densities = {
  "mipmap-mdpi": 48,
  "mipmap-hdpi": 72,
  "mipmap-xhdpi": 96,
  "mipmap-xxhdpi": 144,
  "mipmap-xxxhdpi": 192,
};
for (const [dir, size] of Object.entries(densities)) {
  render(master, size, path.join(repoRoot, "app", "src", "main", "res", dir, "ic_launcher.png"));
  render(round, size, path.join(repoRoot, "app", "src", "main", "res", dir, "ic_launcher_round.png"));
}

render(master, 512, path.join(repoRoot, "marketing", "icon-512.png"));
render(play, 512, path.join(repoRoot, "marketing", "icon-play-512.png"));
