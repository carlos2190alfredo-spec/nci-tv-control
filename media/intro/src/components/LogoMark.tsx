import { interpolate, spring, useCurrentFrame, useVideoConfig } from "remotion";
import { C, H, LOGO_CX, LOGO_CY, LOGO_SCALE, T, W } from "../brand/tokens";
import { clamp, ease, easeInOut, easeSine, pointOnN, ramp } from "./motion";

/**
 * El marco-pantalla se dibuja con trazo degradado; la N se traza de un solo gesto con una
 * cabeza de luz que viaja por ella; al terminar, el nodo aparece con resorte y emite ondas.
 */
export const LogoMark: React.FC = () => {
  const { fps } = useVideoConfig();
  const t = useCurrentFrame() / fps; // todo en segundos

  const frameDraw = ramp(t, T.frameDraw[0], T.frameDraw[1], easeInOut);
  const glassIn = ramp(t, T.glassIn[0], T.glassIn[1], easeSine);
  const nDraw = ramp(t, T.nDraw[0], T.nDraw[1], easeInOut);
  const headVis = interpolate(t, [...T.head], [0, 1, 1, 0], clamp);
  const [hx, hy] = pointOnN(nDraw);
  const node = spring({ frame: (t - T.nodeAt) * fps, fps, config: { damping: 13, stiffness: 90, mass: 0.9 } });
  const breathe = 1 + 0.05 * Math.sin(((t - T.haloIn[1]) / 1.8) * Math.PI * 2);
  const halo = interpolate(t, [T.haloIn[0], T.haloIn[1], 5.45], [0, 1, 0.8], { ...clamp, easing: easeSine }) * (t > T.haloIn[1] ? breathe : 1);
  const ring = (start: number) => {
    const k = ramp(t, start, start + T.rippleLen, ease);
    return { r: 4.6 + k * 28, o: (1 - k) * (1 - k) * 0.6 * (k > 0 ? 1 : 0) };
  };
  const [r1, r2, r3] = T.ripples.map(ring);
  // Brillo que recorre el marco una vez terminado (barrido suave, una sola vez)
  const sweep = ramp(t, T.sweep[0], T.sweep[1], easeInOut);

  const tx = LOGO_CX - 54 * LOGO_SCALE;
  const ty = LOGO_CY - 54 * LOGO_SCALE;

  return (
    <svg width={W} height={H} viewBox={`0 0 ${W} ${H}`} style={{ position: "absolute", inset: 0 }}>
      <defs>
        <linearGradient id="fr" x1="30" y1="32" x2="78" y2="76" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor={C.frameFrom} />
          <stop offset="1" stopColor={C.blue} />
        </linearGradient>
        <linearGradient id="glass" x1="30" y1="32" x2="78" y2="76" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#FFFFFF" stopOpacity="0.07" />
          <stop offset="1" stopColor={C.blue} stopOpacity="0.05" />
        </linearGradient>
        <radialGradient id="head" cx="0.5" cy="0.5" r="0.5">
          <stop offset="0" stopColor="#FFFFFF" stopOpacity="1" />
          <stop offset="0.25" stopColor={C.ice} stopOpacity="0.8" />
          <stop offset="1" stopColor={C.blue} stopOpacity="0" />
        </radialGradient>
        <radialGradient id="bloom" cx="0.5" cy="0.5" r="0.5">
          <stop offset="0" stopColor={C.sky} stopOpacity="0.75" />
          <stop offset="0.35" stopColor={C.blue} stopOpacity="0.3" />
          <stop offset="1" stopColor={C.blue} stopOpacity="0" />
        </radialGradient>
        <linearGradient id="sweep" gradientUnits="userSpaceOnUse" x1={10 + sweep * 100} y1="20" x2={30 + sweep * 100} y2="90">
          <stop offset="0" stopColor="#FFFFFF" stopOpacity="0" />
          <stop offset="0.5" stopColor="#FFFFFF" stopOpacity="0.9" />
          <stop offset="1" stopColor="#FFFFFF" stopOpacity="0" />
        </linearGradient>
      </defs>
      <g transform={`translate(${tx} ${ty}) scale(${LOGO_SCALE})`}>
        {/* Cristal del marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="url(#glass)" opacity={glassIn} />
        {/* Halo del trazo del marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke={C.blue} strokeWidth="8.5" strokeLinecap="round"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - frameDraw} opacity={frameDraw > 0.002 ? 0.14 : 0} />
        {/* Marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke="url(#fr)" strokeWidth="4.5"
          strokeLinecap="round" pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - frameDraw} opacity={frameDraw > 0.002 ? 1 : 0} />
        {/* Barrido de brillo */}
        {sweep > 0 && sweep < 1 ? (
          <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke="url(#sweep)" strokeWidth="4.5" opacity={0.55} />
        ) : null}
        {/* N: halo + trazo */}
        <path d="M42 64V44L66 64V44" fill="none" stroke={C.sky} strokeWidth="10.5" strokeLinecap="round" strokeLinejoin="round"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - nDraw} opacity={nDraw > 0.002 ? 0.16 : 0} />
        <path d="M42 64V44L66 64V44" fill="none" stroke="#FFFFFF" strokeWidth="5.5" strokeLinecap="round" strokeLinejoin="round"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - nDraw} opacity={nDraw > 0.002 ? 1 : 0} />
        {/* Cabeza de luz */}
        <circle cx={hx} cy={hy} r={7} fill="url(#head)" opacity={headVis} />
        {/* Nodo: bloom, ondas, núcleo */}
        <circle cx="66" cy="44" r={20} fill="url(#bloom)" opacity={halo} />
        <circle cx="66" cy="44" r={r1.r} fill="none" stroke={C.sky} strokeWidth="0.9" opacity={r1.o} />
        <circle cx="66" cy="44" r={r2.r} fill="none" stroke={C.ice} strokeWidth="0.7" opacity={r2.o * 0.85} />
        <circle cx="66" cy="44" r={r3.r} fill="none" stroke={C.sky} strokeWidth="0.55" opacity={r3.o * 0.7} />
        <g transform={`translate(66 44) scale(${node}) translate(-66 -44)`}>
          <circle cx="66" cy="44" r="8.5" fill={C.blue} fillOpacity=".28" />
          <circle cx="66" cy="44" r="4.6" fill={C.blue} />
          <circle cx="65" cy="43" r="1.6" fill="#FFFFFF" opacity={0.85} />
        </g>
      </g>
    </svg>
  );
};
