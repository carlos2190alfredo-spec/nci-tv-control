import { interpolate, useCurrentFrame, useVideoConfig } from "remotion";
import { loadFont } from "@remotion/google-fonts/Inter";
import { C, LOGO_CY, T } from "../brand/tokens";
import { clamp, ramp } from "./motion";

const { fontFamily } = loadFont("normal", { weights: ["300", "500", "800"], subsets: ["latin"] });

/** Marca denominativa y lema: entran con fundido, deslizamiento corto y tracking que se cierra (sin blur). */
export const Wordmark: React.FC = () => {
  const { fps } = useVideoConfig();
  const t = useCurrentFrame() / fps;
  const w = ramp(t, T.wordmark[0], T.wordmark[1]);
  const tg = ramp(t, T.tagline[0], T.tagline[1]);
  const line = ramp(t, T.rule[0], T.rule[1]);
  const top = LOGO_CY + 290;
  return (
    <div style={{ position: "absolute", left: 0, right: 0, top, display: "flex", flexDirection: "column", alignItems: "center", fontFamily }}>
      <div style={{
        fontSize: 104, color: C.pearl, opacity: Math.min(1, w * 1.6), whiteSpace: "nowrap",
        letterSpacing: `${interpolate(w, [0, 1], [0.22, -0.01], clamp)}em`, transform: `translateY(${(1 - w) * 30}px)`,
      }}>
        <span style={{ fontWeight: 800 }}>NCI</span>
        <span style={{ fontWeight: 300, color: C.ice }}> TV Control</span>
      </div>
      <div style={{ marginTop: 34, height: 2, width: 420 * line, background: `linear-gradient(90deg, transparent, ${C.blue}, transparent)`, opacity: line * 0.9 }} />
      <div style={{
        marginTop: 30, fontSize: 36, fontWeight: 500, color: C.sky, opacity: Math.min(1, tg * 1.5) * 0.92, whiteSpace: "nowrap",
        letterSpacing: `${interpolate(tg, [0, 1], [0.6, 0.38], clamp)}em`, transform: `translateY(${(1 - tg) * 16}px)`,
      }}>
        EVERY TV. ONE CONTROL.
      </div>
    </div>
  );
};
