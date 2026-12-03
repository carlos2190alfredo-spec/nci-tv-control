import { interpolate, useCurrentFrame, useVideoConfig } from "remotion";
import { AbsoluteFill } from "remotion";
import { C, H, SECONDS, T, W } from "../brand/tokens";
import { clamp, easeSine, ramp } from "./motion";

/** Fondo OLED con dos resplandores ambientales (radial-gradient, sin blur) que derivan muy despacio. */
export const Background: React.FC<{ exit: number }> = ({ exit }) => {
  const { fps } = useVideoConfig();
  const t = useCurrentFrame() / fps;
  const inA = ramp(t, T.bgIn[0], T.bgIn[1], easeSine);
  const drift = interpolate(t, [0, SECONDS], [0, 1], { ...clamp, easing: easeSine });
  const a = inA * (1 - exit);
  return (
    <AbsoluteFill style={{ backgroundColor: C.oled }}>
      <svg width={W} height={H} viewBox={`0 0 ${W} ${H}`}>
        <defs>
          <radialGradient id="glowBlue" cx="0.5" cy="0.5" r="0.5">
            <stop offset="0" stopColor={C.blue} stopOpacity="0.55" />
            <stop offset="0.45" stopColor="#1B3F8F" stopOpacity="0.28" />
            <stop offset="1" stopColor={C.oled} stopOpacity="0" />
          </radialGradient>
          <radialGradient id="glowViolet" cx="0.5" cy="0.5" r="0.5">
            <stop offset="0" stopColor={C.aurora} stopOpacity="0.38" />
            <stop offset="1" stopColor={C.oled} stopOpacity="0" />
          </radialGradient>
          <pattern id="dots" width="54" height="54" patternUnits="userSpaceOnUse">
            <circle cx="27" cy="27" r="1.6" fill="#FFFFFF" fillOpacity="0.07" />
          </pattern>
          <radialGradient id="vignette" cx="0.5" cy="0.42" r="0.7">
            <stop offset="0.55" stopColor={C.oled} stopOpacity="0" />
            <stop offset="1" stopColor={C.oled} stopOpacity="0.85" />
          </radialGradient>
        </defs>
        <g opacity={a}>
          <ellipse cx={820 - 60 * drift} cy={520 + 40 * drift} rx={760} ry={760} fill="url(#glowBlue)" />
          <ellipse cx={180 + 70 * drift} cy={1420 - 50 * drift} rx={720} ry={720} fill="url(#glowViolet)" />
          <rect width={W} height={H} fill="url(#dots)" opacity={0.9} />
          <rect width={W} height={H} fill="url(#vignette)" />
        </g>
      </svg>
    </AbsoluteFill>
  );
};
