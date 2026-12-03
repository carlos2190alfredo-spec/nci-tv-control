import { AbsoluteFill, interpolate, useCurrentFrame } from "remotion";
import { C, LOGO_CY } from "./brand/tokens";
import { Background } from "./components/Background";
import { LogoMark } from "./components/LogoMark";
import { Wordmark } from "./components/Wordmark";
import { clamp, easeInOut, ramp } from "./components/motion";

/** Apertura de 4 s «Signal Lock»: un solo plano con empuje de cámara lento. */
export const NciIntro: React.FC = () => {
  const f = useCurrentFrame();
  const push = interpolate(f, [0, 104], [1.0, 1.06], { ...clamp, easing: easeInOut });
  // Salida: 104→114 se funde a OLED; 114–119 fondo puro (encaja con la ventana de la app).
  const exit = ramp(f, 104, 114, easeInOut);
  const exitScale = 1 + exit * 0.04;
  return (
    <AbsoluteFill style={{ backgroundColor: C.oled }}>
      <Background exit={exit} />
      <AbsoluteFill style={{
        transform: `scale(${push * exitScale})`, transformOrigin: `50% ${LOGO_CY}px`,
        opacity: 1 - exit, filter: exit > 0 ? `blur(${exit * 6}px)` : undefined,
      }}>
        <LogoMark />
        <Wordmark />
      </AbsoluteFill>
    </AbsoluteFill>
  );
};
