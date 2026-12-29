import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const source = readFileSync(new URL('../src/web/liquid-glass.js', import.meta.url), 'utf8');
function optics(canvas) {
  const window = {};
  runInNewContext(source, { window, document: { createElement: () => canvas } });
  return window.PocketLiquid;
}

test('a reversed press settles back to its resting size and frost at different refresh rates', () => {
  const { stepSpring, PRESS, pressedLens } = optics();
  const lens = p => pressedLens(p, { w: 204, h: 48 }, { w: 209, h: 51 }, .35);
  for (const fps of [30, 60, 120]) {
    const state = { x: 0, v: 0 };
    const step = target => stepSpring(state, target, PRESS.omega, PRESS.zeta, 1 / fps);
    for (let i = 0; i < fps / 10; i++) step(1);
    assert.ok(lens(state.x).hx > 102 && lens(state.x).frost < .35);
    for (let i = 0; i < fps * 2 && step(0); i++);
    assert.deepEqual(state, { x: 0, v: 0 });
    assert.equal(lens(state.x).frost, .35);
  }
});

test('the refraction map preserves the center and bends opposing edges inward', () => {
  let pixels;
  const canvas = {
    getContext: () => ({
      createImageData: (w, h) => ({ data: new Uint8ClampedArray(w * h * 4) }),
      putImageData: image => { pixels = image.data; },
    }),
    toDataURL: () => 'data:image/png;base64,',
  };
  const map = context => optics(context).createRefractionMap('rounded', 201, 49, 24, .053, { width: 201, height: 49 });
  assert.ok(map(canvas).scale > 1);
  const red = x => pixels[4 * (24 * canvas.width + x)];
  assert.equal(red(100), 128);
  assert.ok(red(0) > 128 && red(200) < 128);
  assert.equal(map({ getContext: () => null }), null);
});
