// Tokens de marca NCI TV Control (docs/brand/BRAND.md)
export const C = {
  oled: "#04060A",
  blue: "#2F7BFF",
  sky: "#5AA2FF",
  ice: "#A8DCFF",
  aurora: "#7C5CFF",
  pearl: "#EEF3FB",
  frameFrom: "#C9EAFF",
};
export const W = 1080;
export const H = 1920;
// W/H son unidades de diseño (lienzo lógico 1080×1920); el render real es OUT_W×OUT_H (9:16).
export const OUT_W = 720;
export const OUT_H = 1280;
export const FPS = 60;
export const SECONDS = 6;
export const DURATION = FPS * SECONDS; // 6 s × 60 fps = 360 frames
// Línea de tiempo en SEGUNDOS (nada depende de números de frame ni de los fps).
export const T = {
  bgIn: [0.15, 1.9],
  frameDraw: [0.3, 2.0],
  glassIn: [1.4, 2.6],
  nDraw: [1.6, 3.2],
  head: [1.6, 1.75, 3.1, 3.4],
  nodeAt: 3.1,
  haloIn: [3.1, 3.7],
  ripples: [3.15, 3.6, 4.05],
  rippleLen: 1.5,
  sweep: [3.5, 4.8],
  wordmark: [3.2, 4.3],
  rule: [3.4, 4.4],
  tagline: [3.7, 4.8],
  exit: [5.45, 5.833], // fundido a #04060A; los últimos 10 frames son OLED puro
  push: [0, 5.833],
} as const;
// Logo en unidades del SVG original (viewBox 108): centro del marco = (54, 54)
export const LOGO_SCALE = 9.4;
export const LOGO_CX = W / 2;
export const LOGO_CY = Math.round(H * 0.42);
