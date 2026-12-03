import { interpolate, useCurrentFrame } from "remotion";
import { loadFont } from "@remotion/google-fonts/Inter";
import { C, LOGO_CY } from "../brand/tokens";
import { clamp, ramp } from "./motion";

const { fontFamily } = loadFont("normal", { weights: ["300", "500", "800"], subsets: ["latin"] });

/** Marca denominativa y lema: entran de desenfocado a nítido con tracking que se cierra. */
export const Wordmark: React.FC = () => {
  const f = useCurrentFrame();
  const w = ramp(f, 68, 96);
  const t = ramp(f, 82, 106);
  const line = ramp(f, 76, 100);
  const top = LOGO_CY + 290;
  return (
    <div style={{ position: "absolute", left: 0, right: 0, top, display: "flex", flexDirection: "column", alignItems: "center", fontFamily }}>
      <div style={{
        fontSize: 104, color: C.pearl, opacity: w, whiteSpace: "nowrap",
        letterSpacing: `${interpolate(w, [0, 1], [0.32, -0.01], clamp)}em`,
        filter: `blur(${(1 - w) * 14}px)`, transform: `translateY(${(1 - w) * 26}px)`,
      }}>
        <span style={{ fontWeight: 800 }}>NCI</span>
        <span style={{ fontWeight: 300, color: C.ice }}> TV Control</span>
      </div>
      <div style={{ marginTop: 34, height: 2, width: 420 * line, background: `linear-gradient(90deg, transparent, ${C.blue}, transparent)`, opacity: line * 0.9 }} />
      <div style={{
        marginTop: 30, fontSize: 36, fontWeight: 500, color: C.sky, opacity: t * 0.92,
        letterSpacing: `${interpolate(t, [0, 1], [0.7, 0.38], clamp)}em`, filter: `blur(${(1 - t) * 8}px)`,
      }}>
        EVERY TV. ONE CONTROL.
      </div>
    </div>
  );
};
