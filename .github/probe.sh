#!/bin/bash
mkdir -p probe
JARS=$(find ~/.gradle .gradle build -name '*.jar' 2>/dev/null | sort -u)
CP=$(echo "$JARS" | tr '\n' ':')
for j in $JARS; do unzip -Z1 "$j" 2>/dev/null | grep -E '^net/(minecraft/client|fabricmc/fabric/api/(client|resource))/.*\.class$' | grep -v '\$[0-9]'; done | sed 's/\.class$//' | sort -u > probe/classes.txt
for c in net/minecraft/client/Minecraft net/minecraft/client/Options net/minecraft/client/OptionInstance \
  net/minecraft/client/KeyMapping net/minecraft/client/gui/Gui net/minecraft/client/gui/Hud net/minecraft/client/gui/Font \
  net/minecraft/client/gui/screens/Screen net/minecraft/client/gui/GuiGraphicsExtractor net/minecraft/client/gui/components/Button \
  net/minecraft/client/player/LocalPlayer net/minecraft/client/Camera net/minecraft/client/multiplayer/ClientPacketListener \
  net/minecraft/client/multiplayer/PlayerInfo net/minecraft/client/multiplayer/ServerData net/minecraft/client/server/IntegratedServer \
  com/mojang/blaze3d/platform/InputConstants com/mojang/blaze3d/platform/Window net/minecraft/client/input/KeyEvent \
  net/minecraft/client/input/MouseButtonEvent net/minecraft/client/renderer/LightmapRenderStateExtractor \
  $(grep -E 'fabric/api/client/(event/lifecycle/v1/ClientTickEvents|event/lifecycle/v1/ClientLifecycleEvents|keymapping|networking/v1/ClientPlayConnectionEvents|rendering/v1/hud)' probe/classes.txt); do
  echo "=== $c"; javap -cp "$CP" "${c//\//.}" 2>&1
done > probe/signatures.txt
for c in net.minecraft.client.Camera net.minecraft.client.renderer.LightmapRenderStateExtractor net.minecraft.client.renderer.state.LightmapRenderState; do echo "=== $c"; javap -p -c -cp "$CP" $c; done > probe/bytecode.txt 2>&1
for c in net.minecraft.client.gui.components.events.ContainerEventHandler net.minecraft.client.gui.components.events.GuiEventListener net.minecraft.client.Screenshot \
  net.minecraft.client.input.CharacterEvent 'net.minecraft.client.KeyMapping$Category' net.minecraft.resources.Identifier net.minecraft.world.entity.LivingEntity net.minecraft.world.entity.Entity \
  $(for j in $JARS; do unzip -Z1 "$j" 2>/dev/null | grep -E '^net/fabricmc/fabric/api/client/gametest/.*\.class$' | sed 's/\.class$//;s#/#.#g'; done | sort -u); do echo "=== $c"; javap -cp "$CP" "$c"; done > probe/extra.txt 2>&1
