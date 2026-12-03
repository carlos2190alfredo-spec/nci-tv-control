import { Composition } from "remotion";
import { NciIntro } from "./NciIntro";
import { DURATION, FPS, H, W } from "./brand/tokens";

export const RemotionRoot: React.FC = () => (
  <Composition id="NciIntro" component={NciIntro} durationInFrames={DURATION} fps={FPS} width={W} height={H} />
);
