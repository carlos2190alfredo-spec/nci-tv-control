import { Composition } from "remotion";
import { NciIntro } from "./NciIntro";
import { DURATION, FPS, OUT_H, OUT_W } from "./brand/tokens";

export const RemotionRoot: React.FC = () => (
  <Composition id="NciIntro" component={NciIntro} durationInFrames={DURATION} fps={FPS} width={OUT_W} height={OUT_H} />
);
