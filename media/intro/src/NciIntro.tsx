import { AbsoluteFill, interpolate, useCurrentFrame, useVideoConfig } from "remotion";
import { C, H, LOGO_CY, OUT_W, T, W } from "./brand/tokens";
import { Background } from "./components/Background";
import { LogoMark } from "./components/LogoMark";
import { Wordmark } from "./components/Wordmark";
import { clamp, easeInOut, easeSine, ramp } from "./components/motion";

/**
 * Apertura de 6 s «Signal Lock» (60 fps). Un solo plano con empuje de cámara lento y continuo.
 * El diseño vive en un lienzo lógico de 1080×1920 y se escala al tamaño real de render (720×1280).
 */
export const NciIntro: React.FC = () => {
  const { fps } = useVideoConfig();
  const t = useCurrentFrame() / fps;
  const push = interpolate(t, [...T.push], [1.0, 1.07], { ...clamp, easing: easeSine });
  const exit = ramp(t, T.exit[0], T.exit[1], easeInOut);
  return (
    <AbsoluteFill style={{ backgroundColor: C.oled }}>
      <div style={{ position: "absolute", left: 0, top: 0, width: W, height: H, transformOrigin: "0 0", transform: `scale(${OUT_W / W})` }}>
        <Background exit={exit} />
        <AbsoluteFill style={{ transform: `scale(${push})`, transformOrigin: `50% ${LOGO_CY}px`, opacity: 1 - exit, willChange: "transform, opacity" }}>
          <LogoMark />
          <Wordmark />
        </AbsoluteFill>
      </div>
    </AbsoluteFill>
  );
};
