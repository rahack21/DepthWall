precision highp float;
varying vec2 vUv;
varying vec2 vScr;
uniform sampler2D uColor;   // original picture
uniform sampler2D uBack;    // picture with the near objects painted out
uniform sampler2D uDepth;   // r = depth (1 near), g = depth behind objects, b = object edge
uniform sampler2D uClock;
uniform vec2 uSpan;
uniform vec2 uOff;          // eye offset, in screen fractions
uniform float uDolly;       // in/out movement for the unlock animation
uniform float uFocus;       // depth that stays still
uniform float uSteps;       // ray steps for this frame, fewer when nearly still
uniform float uEdge;        // 0 when flat, 1 once parallax is more than a pixel
uniform vec4 uClockRect;    // x, y, 1/w, 1/h in screen fractions
uniform vec2 uClockZ;       // depth, opacity

void main() {
    vec2 os = uOff + (vScr - 0.5) * uDolly;
    vec2 o = os * uSpan;
    float dz = 1.0 / uSteps;

    // Walk from the nearest plane to the farthest until the ray meets the picture.
    float z = 1.0, d = 0.0, pz = 1.0, pd = 0.0;
    for (int i = 0; i <= 20; i++) {
        d = texture2D(uDepth, vUv + o * (z - uFocus)).r;
        if (d >= z || z <= 0.0) break;
        pz = z; pd = d;
        z = max(z - dz, 0.0);
    }
    float hit = z;
    if (pz > z) {
        float lo = z, hi = pz;
        for (int i = 0; i < 3; i++) {
            hit = mix(lo, hi, clamp((d - lo) / max((d - lo) + (hi - pd), 1e-4), 0.05, 0.95));
            float m = texture2D(uDepth, vUv + o * (hit - uFocus)).r;
            if (m >= hit) { lo = hit; d = m; } else { hi = hit; pd = m; }
        }
    }
    vec2 p = vUv + o * (hit - uFocus);
    vec3 col = texture2D(uColor, p).rgb;

    // On the side wall of an object, show what is behind it instead of stretched pixels.
    float e = texture2D(uDepth, p).b * uEdge;
    if (e > 0.01) {
        float zb = texture2D(uDepth, p).g;
        zb = texture2D(uDepth, vUv + o * (zb - uFocus)).g;
        col = mix(col, texture2D(uBack, vUv + o * (zb - uFocus)).rgb, e);
        hit = mix(hit, zb, e);
    }

    if (uClockZ.y > 0.0) {
        vec2 q = (vScr + os * (uClockZ.x - uFocus) - uClockRect.xy) * uClockRect.zw;
        if (q.x > 0.0 && q.x < 1.0 && q.y > 0.0 && q.y < 1.0) {
            // Android bitmaps are premultiplied, so the colour already includes its alpha.
            vec4 c = texture2D(uClock, q) * uClockZ.y * smoothstep(-0.03, 0.03, uClockZ.x - hit);
            col = col * (1.0 - c.a) + c.rgb;
        }
    }
    gl_FragColor = vec4(col, 1.0);
}
