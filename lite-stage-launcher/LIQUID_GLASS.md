# Liquid Glass spec (copied from James's kaa shell, dark mode, "Tinted")

Source: C:\Users\James\Downloads\kaa\src\gfx.rs `draw_liquid_glass` and `draw_glass_card`.
Colours are 0xRRGGBB with alpha 0..1. On Android build these as pre-baked bitmaps / cached
LinearGradient shaders (Mali-400: no clipPath, no RenderEffect, no per-frame allocation).

## Glass surface (panels, header pills, quick-action cluster, dock shelf if any)
Body: vertical gradient
- 0.00  #E8F4FF a=0.38   (luminous top)
- 0.20  #28324B a=dark+0.05
- 0.66  #141A2A a=dark          (dark = 0.06..0.94, ~0.44*tint + 0.30)
- 1.00  #1E2842 a=dark*0.85+0.14
Chromatic inner bevel: stroke 2.2 px, inset 2 px, diagonal gradient (top-left to bottom-right)
- 0.00 #C8F0FF a0.30, 0.35 white a0.05, 0.72 #E8B8FF a0.10, 1.00 #FFD6F6 a0.24
Outer hairline: black a0.26, 0.75 px
Specular rim: stroke 1.3 px, inset 0.6 px, diagonal gradient
- 0.00 white a0.95, 0.18 #C8F0FF a0.56, 0.48 white a0.20, 0.80 #E0C8FF a0.44, 1.00 white a0.76
Soft drop shadow under it (black ~0.30, offset down).

## Glass card / droplet (tiles, chips, icon rims)
Neutral: body white 0.20 -> 0.10 -> #D8EEFF 0.14 (top to bottom);
rim 1 px diagonal white 0.54 -> white 0.16 -> #E4D4FF 0.36.
Tinted (active/focused, tint = the app's accent colour):
body tint lerp white 0.22 at a0.50 -> tint a0.32;
rim tint lerp white 0.70 a0.82 -> tint a0.38 -> tint lerp white 0.35 a0.58.
