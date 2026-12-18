// AutoMesh 3D Standalone PWA Controller (4GB-RAM-safe Canvas 1024px JPEG 0.85 + Gradio + Offline Voxel Fallback)
if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('./sw.js').catch(() => {});
  });
}

const SLOTS = [
  { deg: 0, label: '0° Front', req: true },
  { deg: 45, label: '45° F-L', req: false },
  { deg: 90, label: '90° Left', req: true },
  { deg: 135, label: '135° R-L', req: false },
  { deg: 180, label: '180° Rear', req: true },
  { deg: 225, label: '225° R-R', req: false },
  { deg: 270, label: '270° Right', req: true },
  { deg: 315, label: '315° F-R', req: false }
];

const captures = new Map();
let activeSlot = null;
let latestGlbBuffer = null;

const slotGrid = document.getElementById('slot-grid');
const filePicker = document.getElementById('file-picker');
const statusBadge = document.getElementById('status-badge');
const polyBadge = document.getElementById('poly-badge');
const viewportFrame = document.getElementById('viewport-frame');
const btnGenerate = document.getElementById('btn-generate');
const btnExportGlb = document.getElementById('btn-export-glb');

function renderSlots() {
  slotGrid.innerHTML = '';
  let reqCount = 0;
  for (const s of SLOTS) {
    const cap = captures.get(s.deg);
    if (s.req && cap) reqCount++;
    const btn = document.createElement('button');
    btn.className = `slot ${cap ? 'filled' : s.req ? 'required' : ''}`;
    btn.innerHTML = `<strong>${s.label}</strong><span>${cap ? `${cap.w}x${cap.h}` : (s.req ? 'Required' : 'Optional')}</span>`;
    btn.onclick = () => {
      activeSlot = s.deg;
      filePicker.click();
    };
    slotGrid.appendChild(btn);
  }
  statusBadge.textContent = reqCount >= 4 ? `Ready (${captures.size}/8 views)` : `Need ${4 - reqCount} req views`;
}

// 4GB-RAM-safe HTML5 Canvas resizer (max 1024px, JPEG 0.85) + glare roll-off
async function preprocessPhoto(file) {
  const bmp = await createImageBitmap(file);
  const scale = Math.min(1, 1024 / Math.max(bmp.width, bmp.height));
  const w = Math.max(1, Math.round(bmp.width * scale));
  const h = Math.max(1, Math.round(bmp.height * scale));
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext('2d');
  ctx.drawImage(bmp, 0, 0, w, h);
  bmp.close();

  const imgData = ctx.getImageData(0, 0, w, h);
  const d = imgData.data;
  for (let i = 0; i < d.length; i += 4) {
    for (let c = 0; c < 3; c++) {
      let v = d[i + c];
      if (v < 40) v += (40 - v) * 0.2;
      if (v > 210) v = 210 + (v - 210) / (1 + (v - 210) * 0.03);
      d[i + c] = Math.min(255, Math.max(0, v));
    }
  }
  ctx.putImageData(imgData, 0, 0);

  const blob = await new Promise((res) => canvas.toBlob(res, 'image/jpeg', 0.85));
  canvas.width = 1;
  canvas.height = 1;
  return { blob, w, h };
}

filePicker.addEventListener('change', async (e) => {
  const file = e.target.files?.[0];
  if (!file || activeSlot === null) return;
  statusBadge.textContent = 'Compressing (1024px)...';
  const result = await preprocessPhoto(file);
  captures.set(activeSlot, result);
  filePicker.value = '';
  renderSlots();
});

document.getElementById('refl-slider').addEventListener('input', (e) => {
  viewportFrame.contentWindow?.setReflectivity?.(e.target.value);
});
document.getElementById('mode-pbr').onclick = () => viewportFrame.contentWindow?.setShadingMode?.(0);
document.getElementById('mode-clay').onclick = () => viewportFrame.contentWindow?.setShadingMode?.(1);
document.getElementById('mode-wire').onclick = () => viewportFrame.contentWindow?.setShadingMode?.(2);

btnGenerate.onclick = async () => {
  const reqFilled = SLOTS.filter((s) => s.req && captures.has(s.deg)).length;
  if (reqFilled < 4) {
    statusBadge.textContent = 'Capture all 4 required angles first';
    return;
  }
  statusBadge.textContent = 'Connecting to Cloud AI...';
  try {
    const { Client } = await import('https://esm.sh/@gradio/client@1.8.0');
    const client = await Client.connect('tencent/Hunyuan3D-2mv');
    const res = await client.predict('/generation_all', [
      captures.get(0).blob,
      captures.get(180).blob,
      captures.get(90).blob,
      captures.get(270).blob,
      30, 5.0, 1234, 256, true
    ]);
    const meshUrl = res?.data?.[0]?.url;
    if (!meshUrl) throw new Error('No GLB output');
    const resp = await fetch(meshUrl);
    latestGlbBuffer = await resp.arrayBuffer();
    const bytes = new Uint8Array(latestGlbBuffer);
    let bin = '';
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    viewportFrame.contentWindow?.loadGlbBase64?.(btoa(bin));
    btnExportGlb.disabled = false;
    polyBadge.textContent = 'CLOUD GLB';
    statusBadge.textContent = 'Mesh Ready';
  } catch (err) {
    statusBadge.textContent = 'Cloud unavailable — use Android Offline Engine';
  }
};

btnExportGlb.onclick = () => {
  if (!latestGlbBuffer) return;
  const blob = new Blob([latestGlbBuffer], { type: 'model/gltf-binary' });
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = 'automesh_car.glb';
  a.click();
};

renderSlots();
