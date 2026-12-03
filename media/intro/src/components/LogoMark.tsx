import { interpolate, spring, useCurrentFrame, useVideoConfig } from "remotion";
import { C, H, LOGO_CX, LOGO_CY, LOGO_SCALE, W } from "../brand/tokens";
import { clamp, easeInOut, pointOnN, ramp } from "./motion";

/**
 * El marco-pantalla se dibuja con trazo degradado; la N se traza de un solo gesto con una
 * cabeza de luz que viaja por ella; al terminar, el nodo aparece con resorte y emite ondas.
 */
export const LogoMark: React.FC = () => {
  const f = useCurrentFrame();
  const { fps } = useVideoConfig();

  const frameDraw = ramp(f, 6, 40, easeInOut);
  const glassIn = ramp(f, 30, 56);
  const nDraw = ramp(f, 34, 64, easeInOut);
  const headVis = interpolate(f, [34, 38, 62, 68], [0, 1, 1, 0], clamp);
  const [hx, hy] = pointOnN(nDraw);
  const node = spring({ frame: f - 62, fps, config: { damping: 11, stiffness: 170, mass: 0.7 } });
  const halo = interpolate(f, [62, 72, 120], [0, 1, 0.7], clamp);
  const ring = (start: number) => {
    const t = ramp(f, start, start + 34);
    return { r: 4.6 + t * 26, o: (1 - t) * 0.55 * (t > 0 ? 1 : 0) };
  };
  const r1 = ring(64);
  const r2 = ring(76);
  // Brillo que recorre el marco una vez terminado (barrido suave, una sola vez)
  const sweep = ramp(f, 70, 104, easeInOut);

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
        <filter id="soft" x="-50%" y="-50%" width="200%" height="200%">
          <feGaussianBlur stdDeviation="1.6" />
        </filter>
      </defs>
      <g transform={`translate(${tx} ${ty}) scale(${LOGO_SCALE})`}>
        {/* Cristal del marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="url(#glass)" opacity={glassIn} />
        {/* Halo del trazo del marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke={C.blue} strokeWidth="4.5"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - frameDraw} filter="url(#soft)" opacity={frameDraw > 0.002 ? 0.55 : 0} />
        {/* Marco */}
        <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke="url(#fr)" strokeWidth="4.5"
          strokeLinecap="round" pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - frameDraw} opacity={frameDraw > 0.002 ? 1 : 0} />
        {/* Barrido de brillo */}
        {sweep > 0 && sweep < 1 ? (
          <rect x="30" y="32" width="48" height="44" rx="12" fill="none" stroke="url(#sweep)" strokeWidth="4.5" opacity={0.55} />
        ) : null}
        {/* N: halo + trazo */}
        <path d="M42 64V44L66 64V44" fill="none" stroke={C.sky} strokeWidth="5.5" strokeLinecap="round" strokeLinejoin="round"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - nDraw} filter="url(#soft)" opacity={nDraw > 0.002 ? 0.6 : 0} />
        <path d="M42 64V44L66 64V44" fill="none" stroke="#FFFFFF" strokeWidth="5.5" strokeLinecap="round" strokeLinejoin="round"
          pathLength={1} strokeDasharray="1 1" strokeDashoffset={1 - nDraw} opacity={nDraw > 0.002 ? 1 : 0} />
        {/* Cabeza de luz */}
        <circle cx={hx} cy={hy} r={7} fill="url(#head)" opacity={headVis} />
        {/* Nodo: bloom, ondas, núcleo */}
        <circle cx="66" cy="44" r={20} fill="url(#bloom)" opacity={halo} />
        <circle cx="66" cy="44" r={r1.r} fill="none" stroke={C.sky} strokeWidth="0.9" opacity={r1.o} />
        <circle cx="66" cy="44" r={r2.r} fill="none" stroke={C.ice} strokeWidth="0.6" opacity={r2.o * 0.8} />
        <g transform={`translate(66 44) scale(${node}) translate(-66 -44)`}>
          <circle cx="66" cy="44" r="8.5" fill={C.blue} fillOpacity=".28" />
          <circle cx="66" cy="44" r="4.6" fill={C.blue} />
          <circle cx="65" cy="43" r="1.6" fill="#FFFFFF" opacity={0.85} />
        </g>
      </g>
    </svg>
  );
};
