import { Easing, interpolate } from "remotion";
export const clamp = { extrapolateLeft: "clamp", extrapolateRight: "clamp" } as const;
export const easeSine = Easing.bezier(0.37, 0, 0.63, 1); // sine in-out
export const ease = Easing.bezier(0.22, 1, 0.36, 1); // easeOutQuint-like
export const easeInOut = Easing.bezier(0.65, 0, 0.35, 1);
// Todas las funciones trabajan en SEGUNDOS (t = frame / fps)
export const ramp = (f: number, a: number, b: number, e = ease) => interpolate(f, [a, b], [0, 1], { ...clamp, easing: e });
// Punto sobre la polilínea de la N (unidades del logo)
const N_PTS: [number, number][] = [[42, 64], [42, 44], [66, 64], [66, 44]];
const segLen = N_PTS.slice(1).map((p, i) => Math.hypot(p[0] - N_PTS[i][0], p[1] - N_PTS[i][1]));
const total = segLen.reduce((a, b) => a + b, 0);
export const pointOnN = (t: number): [number, number] => {
  let d = Math.min(Math.max(t, 0), 1) * total;
  for (let i = 0; i < segLen.length; i++) {
    if (d <= segLen[i] || i === segLen.length - 1) {
      const k = segLen[i] === 0 ? 0 : Math.min(d / segLen[i], 1);
      const a = N_PTS[i], b = N_PTS[i + 1];
      return [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k];
    }
    d -= segLen[i];
  }
  return N_PTS[N_PTS.length - 1];
};
