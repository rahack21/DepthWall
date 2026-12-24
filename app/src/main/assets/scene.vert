attribute vec2 aPos;
uniform vec2 uCenter;   // image-space centre of the visible crop
uniform vec2 uSpan;     // image-space size of the visible crop
varying vec2 vUv;
varying vec2 vScr;      // screen position, 0..1, y down
void main() {
    vScr = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5);
    vUv = uCenter + (vScr - 0.5) * uSpan;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
