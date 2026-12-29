/* bilalgursen/liquid-glass @ eb79ea775ff7f099145a2731c4468dc756337fbf
 * controls/glass/{physics,refractionMap}.ts with TypeScript removed.
MIT License

Copyright (c) 2026 Bilal Abdullah Gürşen

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
*/
;(() => {
function stepSpring(s, target, omega, zeta, dt) {
    const d = s.x - target;
    if (zeta > 0.9995) {
        const b = s.v + omega * d;
        const e = Math.exp(-omega * dt);
        s.x = target + (d + b * dt) * e;
        s.v = (s.v - omega * b * dt) * e;
    } else {
        const wd = omega * Math.sqrt(1 - zeta * zeta);
        const b = (s.v + zeta * omega * d) / wd;
        const e = Math.exp(-zeta * omega * dt);
        const cos = Math.cos(wd * dt);
        const sin = Math.sin(wd * dt);
        const x = (d * cos + b * sin) * e;
        s.x = target + x;
        s.v = e * wd * (b * cos - d * sin) - zeta * omega * x;
    }
    const settled = Math.abs(s.x - target) < 5e-4 * Math.max(1, Math.abs(target)) && Math.abs(s.v) < 0.005;
    if (settled) {
        s.x = target;
        s.v = 0;
    }
    return !settled;
}
const PRESS = {
    omega: 16,
    zeta: 0.6
};
const HOVER_X = {
    omega: 17,
    zeta: 0.42
};
const HOVER_Y = {
    omega: 12,
    zeta: 0.34
};
const lerp = (a, b, t)=>a + (b - a) * t;
const saturate = (v)=>Math.max(0, Math.min(1, v));
const sliderOptics = {
    refraction: 37,
    restRefraction: 6,
    bevelWidth: 62,
    cornerRadius: 126,
    magnification: 0,
    dispersion: 0.12,
    blurCenter: 0.35,
    blurEdge: 2.2,
    frostBlur: 4,
    rimIntensity: 0.55,
    topReflection: 0.3,
    innerShading: 0.1,
    causticStrength: 0.08,
    shadowOpacity: 0.12,
    shadowSoftness: 34,
    shadowOffset: 22
};
function pressedLens(press, rest, lens, frostAtRest, o = sliderOptics) {
    const p = Math.max(-0.12, Math.min(1.15, press));
    const pc = saturate(press);
    const hx = lerp(rest.w / 2, lens.w / 2, p);
    const hy = lerp(rest.h / 2, lens.h / 2, p);
    const frost = frostAtRest * (1 - pc);
    const clear = 1 - frost;
    return {
        hx,
        hy,
        radius: Math.min(lerp(rest.h / 2, o.cornerRadius, pc), Math.min(hx, hy) - 1),
        bevel: Math.max(lerp(rest.h * 0.42, o.bevelWidth, pc), 2),
        refract: lerp(o.restRefraction, o.refraction, pc) * lerp(0.06, 1, clear),
        mag: o.magnification * pc,
        disp: o.dispersion * clear,
        blurCenter: lerp(o.blurCenter, o.frostBlur, frost),
        blurEdge: lerp(o.blurEdge, o.frostBlur, frost),
        frost,
        rim: o.rimIntensity * lerp(0.04, 1, clear),
        caustic: o.causticStrength * clear,
        inner: o.innerShading * clear,
        topRefl: o.topReflection * clear,
        shadowOpacity: o.shadowOpacity * lerp(0.55, 1, pc) * clear,
        shadowSoftness: o.shadowSoftness * lerp(0.6, 1, pc),
        shadowOffset: o.shadowOffset * lerp(0.5, 1, pc)
    };
}

const glassShapes = [
    'rounded',
    'rectangle',
    'circle',
    'ellipse'
];
const smoothstep = (a, b, x)=>{
    const t = Math.min(Math.max((x - a) / (b - a), 0), 1);
    return t * t * (3 - 2 * t);
};
function sdBox(px, py, bx, by) {
    const dx = Math.abs(px) - bx;
    const dy = Math.abs(py) - by;
    return Math.hypot(Math.max(dx, 0), Math.max(dy, 0)) + Math.min(Math.max(dx, dy), 0);
}
function sdEllipse(px, py, a, b) {
    const k0 = Math.hypot(px / a, py / b);
    const k1 = Math.hypot(px / (a * a), py / (b * b));
    return k1 === 0 ? -Math.min(a, b) : k0 * (k0 - 1) / k1;
}
function createRefractionMap(shape, width, height, radius, strength, basis) {
    const w = Math.max(1, Math.round(width));
    const h = Math.max(1, Math.round(height));
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    const hx = width / 2;
    const hy = height / 2;
    const minHalf = Math.min(hx, hy);
    const r = Math.min(radius, minHalf);
    const offsets = new Float32Array(w * h * 2);
    let max = 0;
    for(let y = 0; y < h; y++){
        for(let x = 0; x < w; x++){
            const px = x + 0.5 - hx;
            const py = y + 0.5 - hy;
            let d;
            let ratio;
            if (shape === 'circle') {
                d = Math.hypot(px, py) - hx;
                ratio = Math.hypot(px, py) / hx;
            } else if (shape === 'ellipse') {
                d = sdEllipse(px, py, hx, hy);
                ratio = Math.hypot(px / hx, py / hy);
            } else {
                d = shape === 'rounded' ? sdBox(px, py, hx - r, hy - r) - r : sdBox(px, py, hx, hy);
                ratio = Math.min(Math.max(1 - Math.abs(d) / minHalf, 0), 1);
            }
            const len = Math.max(Math.hypot(px, py), 0.0001);
            const k = strength * Math.pow(Math.min(ratio, 1), 8) * smoothstep(1.5, -0.5, d);
            const ox = -px / len * k * basis.width;
            const oy = -py / len * k * basis.height;
            offsets[(y * w + x) * 2] = ox;
            offsets[(y * w + x) * 2 + 1] = oy;
            max = Math.max(max, Math.abs(ox), Math.abs(oy));
        }
    }
    const scale = Math.max(max * 2, 1);
    const image = ctx.createImageData(w, h);
    for(let i = 0; i < w * h; i++){
        image.data[i * 4] = Math.round((offsets[i * 2] / scale + 0.5) * 255);
        image.data[i * 4 + 1] = Math.round((offsets[i * 2 + 1] / scale + 0.5) * 255);
        image.data[i * 4 + 2] = 128;
        image.data[i * 4 + 3] = 255;
    }
    ctx.putImageData(image, 0, 0);
    return {
        href: canvas.toDataURL(),
        scale
    };
}

window.PocketLiquid = {stepSpring, PRESS, HOVER_X, HOVER_Y, pressedLens, createRefractionMap};
})();
