/**
 * AutoMesh 3D — Zero-Dependency WebGL2 Studio PBR Viewport & Binary GLB 2.0 Loader
 * Supports touch orbit, pinch-zoom, studio softbox reflection environment,
 * PBR / Clay / Wireframe modes, and chunked AndroidBridge GLB transfer.
 */
(function () {
  const canvas = document.getElementById('gl-canvas');
  const gl = canvas.getContext('webgl2', { antialias: true, alpha: true, powerPreference: 'high-performance' })
    || canvas.getContext('webgl', { antialias: true, alpha: true });

  if (!gl) {
    console.error('WebGL unavailable');
    return;
  }

  let shadingMode = 0; // 0 = PBR, 1 = Clay, 2 = Wireframe
  let reflectivity = 0.65;
  let autoSpin = false;

  // Spherical orbit camera state
  const cam = {
    azimuth: 0.62,
    elevation: 0.34,
    distance: 3.1,
    targetAz: 0.62,
    targetEl: 0.34,
    targetDist: 3.1,
    panY: 0.0,
  };

  // Pointer / touch tracking
  const pointers = new Map();
  let lastPinchDist = null;

  canvas.addEventListener('pointerdown', (e) => {
    canvas.setPointerCapture(e.pointerId);
    pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (pointers.size === 2) {
      const pts = Array.from(pointers.values());
      lastPinchDist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
    }
  });

  canvas.addEventListener('pointermove', (e) => {
    const prev = pointers.get(e.pointerId);
    if (!prev) return;
    const dx = e.clientX - prev.x;
    const dy = e.clientY - prev.y;
    pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

    if (pointers.size === 1) {
      cam.targetAz -= dx * 0.0085;
      cam.targetEl = Math.max(-0.25, Math.min(1.25, cam.targetEl + dy * 0.0075));
    } else if (pointers.size === 2) {
      const pts = Array.from(pointers.values());
      const dist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
      if (lastPinchDist !== null && dist > 1) {
        const delta = lastPinchDist - dist;
        cam.targetDist = Math.max(1.3, Math.min(7.5, cam.targetDist + delta * 0.012));
      }
      lastPinchDist = dist;
    }
  });

  function removePointer(e) {
    pointers.delete(e.pointerId);
    if (pointers.size < 2) lastPinchDist = null;
  }
  canvas.addEventListener('pointerup', removePointer);
  canvas.addEventListener('pointercancel', removePointer);
  canvas.addEventListener('wheel', (e) => {
    e.preventDefault();
    cam.targetDist = Math.max(1.3, Math.min(7.5, cam.targetDist + e.deltaY * 0.0025));
  }, { passive: false });

  // Shaders
  const meshVS = `
    attribute vec3 aPos;
    attribute vec3 aNorm;
    attribute vec2 aUv;
    uniform mat4 uMvp;
    uniform mat4 uModel;
    varying vec3 vWorldPos;
    varying vec3 vNorm;
    varying vec2 vUv;
    void main() {
      vec4 wp = uModel * vec4(aPos, 1.0);
      vWorldPos = wp.xyz;
      vNorm = mat3(uModel) * aNorm;
      vUv = aUv;
      gl_Position = uMvp * vec4(aPos, 1.0);
    }
  `;

  const meshFS = `
    precision highp float;
    varying vec3 vWorldPos;
    varying vec3 vNorm;
    varying vec2 vUv;

    uniform vec3 uCamPos;
    uniform float uReflectivity;
    uniform int uShadingMode; // 0=PBR, 1=Clay, 2=Wireframe
    uniform int uHasTexture;
    uniform sampler2D uTex;
    uniform vec4 uBaseColor;

    // Procedural automotive studio softbox environment reflection
    vec3 sampleStudioEnv(vec3 R) {
      float up = clamp(R.y * 0.5 + 0.5, 0.0, 1.0);
      vec3 sky = mix(vec3(0.05, 0.07, 0.11), vec3(0.22, 0.28, 0.38), pow(up, 1.4));
      // Overhead softbox strips
      float strip1 = smoothstep(0.65, 0.94, R.y) * smoothstep(0.55, 0.05, abs(R.x));
      float strip2 = smoothstep(0.18, 0.42, R.y) * smoothstep(0.85, 0.98, abs(R.x));
      // Cyan horizon studio rim
      float rim = exp(-abs(R.y - 0.08) * 14.0) * 0.42;
      vec3 col = sky + vec3(0.95, 0.98, 1.0) * strip1 * 1.35 + vec3(0.75, 0.88, 1.0) * strip2 * 0.75;
      col += vec3(0.0, 0.75, 0.95) * rim;
      return col;
    }

    void main() {
      vec3 N = normalize(vNorm);
      vec3 V = normalize(uCamPos - vWorldPos);

      if (uShadingMode == 2) {
        // Wireframe / Holographic Edge Shader
        float fres = pow(1.0 - max(dot(N, V), 0.0), 2.0);
        vec3 wireCol = mix(vec3(0.0, 0.72, 0.88), vec3(0.45, 0.98, 1.0), fres);
        gl_FragColor = vec4(wireCol, 1.0);
        return;
      }

      vec3 albedo;
      if (uShadingMode == 1) {
        albedo = vec3(0.76, 0.79, 0.84); // Automotive sculpting clay
      } else if (uHasTexture == 1) {
        albedo = texture2D(uTex, vUv).rgb;
      } else {
        albedo = uBaseColor.rgb;
      }

      // Studio three-point lighting
      vec3 L1 = normalize(vec3(2.2, 3.5, 2.4));
      vec3 L2 = normalize(vec3(-2.6, 1.8, -1.5));
      vec3 L3 = normalize(vec3(0.0, -1.0, 2.0));

      float diff1 = max(dot(N, L1), 0.0);
      float diff2 = max(dot(N, L2), 0.0) * 0.45;
      float bounce = max(dot(N, L3), 0.0) * 0.14;
      float hemi = 0.22 + 0.18 * (N.y * 0.5 + 0.5);

      vec3 lit = albedo * (hemi + diff1 * 0.88 + diff2 + bounce);

      if (uShadingMode == 0) {
        // Glossy clearcoat PBR reflection & specular highlights
        vec3 R = reflect(-V, N);
        vec3 env = sampleStudioEnv(R);
        float fresnel = 0.04 + 0.96 * pow(1.0 - max(dot(N, V), 0.0), 4.0);
        vec3 H1 = normalize(L1 + V);
        float specPow = mix(18.0, 96.0, uReflectivity);
        float spec = pow(max(dot(N, H1), 0.0), specPow) * mix(0.18, 1.15, uReflectivity);

        float envWeight = fresnel * uReflectivity * 0.95 + uReflectivity * 0.14;
        lit = mix(lit, env, clamp(envWeight, 0.0, 0.78)) + vec3(spec);
      } else {
        // Soft clay sheen
        vec3 H1 = normalize(L1 + V);
        float spec = pow(max(dot(N, H1), 0.0), 16.0) * 0.12;
        lit += vec3(spec);
      }

      // Subtle ACES-like tone mapping
      lit = lit / (lit + vec3(0.32));
      lit = pow(lit, vec3(1.0 / 1.12));
      gl_FragColor = vec4(lit, 1.0);
    }
  `;

  const gridVS = `
    attribute vec3 aPos;
    attribute vec4 aCol;
    uniform mat4 uMvp;
    varying vec4 vCol;
    void main() {
      vCol = aCol;
      gl_Position = uMvp * vec4(aPos, 1.0);
    }
  `;

  const gridFS = `
    precision mediump float;
    varying vec4 vCol;
    void main() {
      gl_FragColor = vCol;
    }
  `;

  function compileShader(type, src) {
    const s = gl.createShader(type);
    gl.shaderSource(s, src);
    gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) {
      console.error(gl.getShaderInfoLog(s));
    }
    return s;
  }

  function createProgram(vsSrc, fsSrc) {
    const p = gl.createProgram();
    gl.attachShader(p, compileShader(gl.VERTEX_SHADER, vsSrc));
    gl.attachShader(p, compileShader(gl.FRAGMENT_SHADER, fsSrc));
    gl.linkProgram(p);
    return p;
  }

  const meshProg = createProgram(meshVS, meshFS);
  const gridProg = createProgram(gridVS, gridFS);

  // Build studio turntable floor grid & calibration ring
  const gridVerts = [];
  const gridCols = [];
  const floorY = -0.38;
  const gridExtent = 2.2;
  const step = 0.22;
  for (let x = -gridExtent; x <= gridExtent + 0.001; x += step) {
    const isMajor = Math.abs(x) < 0.01;
    const a = isMajor ? 0.28 : 0.11;
    gridVerts.push(x, floorY, -gridExtent, x, floorY, gridExtent);
    gridCols.push(0.0, 0.9, 1.0, a, 0.0, 0.9, 1.0, a);
  }
  for (let z = -gridExtent; z <= gridExtent + 0.001; z += step) {
    const isMajor = Math.abs(z) < 0.01;
    const a = isMajor ? 0.28 : 0.11;
    gridVerts.push(-gridExtent, floorY, z, gridExtent, floorY, z);
    gridCols.push(0.0, 0.9, 1.0, a, 0.0, 0.9, 1.0, a);
  }
  // Turntable ring
  const ringSegs = 64;
  const ringR = 1.38;
  for (let i = 0; i < ringSegs; i++) {
    const a0 = (i / ringSegs) * Math.PI * 2;
    const a1 = ((i + 1) / ringSegs) * Math.PI * 2;
    gridVerts.push(
      Math.cos(a0) * ringR, floorY + 0.002, Math.sin(a0) * ringR,
      Math.cos(a1) * ringR, floorY + 0.002, Math.sin(a1) * ringR
    );
    gridCols.push(0.0, 0.9, 1.0, 0.48, 0.0, 0.9, 1.0, 0.48);
  }

  const gridPosBuf = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, gridPosBuf);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(gridVerts), gl.STATIC_DRAW);

  const gridColBuf = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, gridColBuf);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(gridCols), gl.STATIC_DRAW);
  const gridLineCount = gridVerts.length / 3;

  // Active loaded primitives list
  let loadedPrimitives = [];
  let modelScale = 1.0;
  let modelCenter = [0, 0, 0];

  function clearMeshes() {
    for (const p of loadedPrimitives) {
      if (p.posBuf) gl.deleteBuffer(p.posBuf);
      if (p.normBuf) gl.deleteBuffer(p.normBuf);
      if (p.uvBuf) gl.deleteBuffer(p.uvBuf);
      if (p.idxBuf) gl.deleteBuffer(p.idxBuf);
      if (p.wireBuf) gl.deleteBuffer(p.wireBuf);
      if (p.texture) gl.deleteTexture(p.texture);
    }
    loadedPrimitives = [];
  }

  function computeFlatOrSmoothNormals(positions, indices) {
    const normals = new Float32Array(positions.length);
    const count = indices ? indices.length : positions.length / 3;
    for (let i = 0; i + 2 < count; i += 3) {
      const ia = (indices ? indices[i] : i) * 3;
      const ib = (indices ? indices[i + 1] : i + 1) * 3;
      const ic = (indices ? indices[i + 2] : i + 2) * 3;
      const abx = positions[ib] - positions[ia];
      const aby = positions[ib + 1] - positions[ia + 1];
      const abz = positions[ib + 2] - positions[ia + 2];
      const acx = positions[ic] - positions[ia];
      const acy = positions[ic + 1] - positions[ia + 1];
      const acz = positions[ic + 2] - positions[ia + 2];
      const nx = aby * acz - abz * acy;
      const ny = abz * acx - abx * acz;
      const nz = abx * acy - aby * acx;
      normals[ia] += nx; normals[ia + 1] += ny; normals[ia + 2] += nz;
      normals[ib] += nx; normals[ib + 1] += ny; normals[ib + 2] += nz;
      normals[ic] += nx; normals[ic + 1] += ny; normals[ic + 2] += nz;
    }
    for (let v = 0; v < positions.length / 3; v++) {
      const o = v * 3;
      const len = Math.hypot(normals[o], normals[o + 1], normals[o + 2]) || 1;
      normals[o] /= len;
      normals[o + 1] /= len;
      normals[o + 2] /= len;
    }
    return normals;
  }

  function buildWireIndices(indices, vertCount) {
    const count = indices ? indices.length : vertCount;
    // Cap wire segments for smooth 60fps performance
    const stepTri = count / 3 > 18000 ? 2 : 1;
    const out = new Uint32Array(Math.ceil(count / (3 * stepTri)) * 6);
    let p = 0;
    for (let i = 0; i + 2 < count; i += 3 * stepTri) {
      const a = indices ? indices[i] : i;
      const b = indices ? indices[i + 1] : i + 1;
      const c = indices ? indices[i + 2] : i + 2;
      out[p++] = a; out[p++] = b;
      out[p++] = b; out[p++] = c;
      out[p++] = c; out[p++] = a;
    }
    return out.subarray(0, p);
  }

  function loadGlbArrayBuffer(arrayBuffer) {
    const dv = new DataView(arrayBuffer);
    if (dv.byteLength < 20) return;
    const magic = dv.getUint32(0, true);
    if (magic !== 0x46546C67) {
      console.error('Not a valid GLB binary');
      return;
    }

    let offset = 12;
    let gltfJson = null;
    let binSlice = null;

    while (offset + 8 <= dv.byteLength) {
      const chunkLen = dv.getUint32(offset, true);
      const chunkType = dv.getUint32(offset + 4, true);
      const chunkDataOffset = offset + 8;
      if (chunkType === 0x4E4F534A) {
        const jsonText = new TextDecoder().decode(new Uint8Array(arrayBuffer, chunkDataOffset, chunkLen));
        gltfJson = JSON.parse(jsonText);
      } else if (chunkType === 0x004E4942) {
        binSlice = arrayBuffer.slice(chunkDataOffset, chunkDataOffset + chunkLen);
      }
      offset = chunkDataOffset + chunkLen;
    }

    if (!gltfJson || !binSlice) return;
    clearMeshes();

    const accessors = gltfJson.accessors || [];
    const bufferViews = gltfJson.bufferViews || [];
    const materials = gltfJson.materials || [];
    const textures = gltfJson.textures || [];
    const images = gltfJson.images || [];

    function readAccessor(accIdx) {
      const acc = accessors[accIdx];
      if (!acc) return null;
      const bv = bufferViews[acc.bufferView];
      const byteOffset = (bv.byteOffset || 0) + (acc.byteOffset || 0);
      const numComps = acc.type === 'VEC3' ? 3 : acc.type === 'VEC2' ? 2 : acc.type === 'VEC4' ? 4 : 1;
      const count = acc.count * numComps;
      const stride = bv.byteStride || 0;

      if (acc.componentType === 5126) { // FLOAT
        if (stride === 0 || stride === numComps * 4) {
          return new Float32Array(binSlice, byteOffset, count);
        }
        const out = new Float32Array(count);
        const view = new DataView(binSlice);
        for (let i = 0; i < acc.count; i++) {
          for (let c = 0; c < numComps; c++) {
            out[i * numComps + c] = view.getFloat32(byteOffset + i * stride + c * 4, true);
          }
        }
        return out;
      }
      if (acc.componentType === 5123) { // UNSIGNED_SHORT
        return new Uint16Array(binSlice, byteOffset, count);
      }
      if (acc.componentType === 5125) { // UNSIGNED_INT
        return new Uint32Array(binSlice, byteOffset, count);
      }
      if (acc.componentType === 5121) { // UNSIGNED_BYTE
        return new Uint8Array(binSlice, byteOffset, count);
      }
      return null;
    }

    let minX = Infinity, minY = Infinity, minZ = Infinity;
    let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;

    const meshes = gltfJson.meshes || [];
    for (const m of meshes) {
      for (const prim of (m.primitives || [])) {
        const posAcc = prim.attributes && prim.attributes.POSITION;
        if (posAcc === undefined) continue;
        const pos = readAccessor(posAcc);
        if (!pos) continue;

        for (let i = 0; i < pos.length; i += 3) {
          if (pos[i] < minX) minX = pos[i];
          if (pos[i + 1] < minY) minY = pos[i + 1];
          if (pos[i + 2] < minZ) minZ = pos[i + 2];
          if (pos[i] > maxX) maxX = pos[i];
          if (pos[i + 1] > maxY) maxY = pos[i + 1];
          if (pos[i + 2] > maxZ) maxZ = pos[i + 2];
        }

        const rawIdx = prim.indices !== undefined ? readAccessor(prim.indices) : null;
        let indices32 = null;
        if (rawIdx) {
          indices32 = rawIdx instanceof Uint32Array ? rawIdx : new Uint32Array(rawIdx);
        } else {
          indices32 = new Uint32Array(pos.length / 3);
          for (let k = 0; k < indices32.length; k++) indices32[k] = k;
        }

        let norm = prim.attributes.NORMAL !== undefined ? readAccessor(prim.attributes.NORMAL) : null;
        if (!norm) norm = computeFlatOrSmoothNormals(pos, indices32);

        let uv = prim.attributes.TEXCOORD_0 !== undefined ? readAccessor(prim.attributes.TEXCOORD_0) : null;
        if (!uv) uv = new Float32Array((pos.length / 3) * 2);

        const posBuf = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, posBuf);
        gl.bufferData(gl.ARRAY_BUFFER, pos, gl.STATIC_DRAW);

        const normBuf = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, normBuf);
        gl.bufferData(gl.ARRAY_BUFFER, norm, gl.STATIC_DRAW);

        const uvBuf = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, uvBuf);
        gl.bufferData(gl.ARRAY_BUFFER, uv, gl.STATIC_DRAW);

        const idxBuf = gl.createBuffer();
        gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, idxBuf);
        const supportsUint = gl instanceof WebGL2RenderingContext || gl.getExtension('OES_element_index_uint');
        let idxType = gl.UNSIGNED_INT;
        if (supportsUint) {
          gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, indices32, gl.STATIC_DRAW);
        } else {
          idxType = gl.UNSIGNED_SHORT;
          gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(indices32), gl.STATIC_DRAW);
        }

        const wireIndices = buildWireIndices(indices32, pos.length / 3);
        const wireBuf = gl.createBuffer();
        gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, wireBuf);
        if (supportsUint) {
          gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, wireIndices, gl.STATIC_DRAW);
        } else {
          gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(wireIndices), gl.STATIC_DRAW);
        }

        let glTex = null;
        let hasTexture = false;
        let baseColor = [0.75, 0.80, 0.88, 1.0];

        if (prim.material !== undefined && materials[prim.material]) {
          const mat = materials[prim.material];
          const pbr = mat.pbrMetallicRoughness || {};
          if (pbr.baseColorFactor) baseColor = pbr.baseColorFactor;
          if (pbr.baseColorTexture && textures[pbr.baseColorTexture.index]) {
            const texDef = textures[pbr.baseColorTexture.index];
            const imgDef = images[texDef.source];
            if (imgDef && imgDef.bufferView !== undefined) {
              const bv = bufferViews[imgDef.bufferView];
              const imgBytes = new Uint8Array(binSlice, bv.byteOffset || 0, bv.byteLength);
              const blob = new Blob([imgBytes], { type: imgDef.mimeType || 'image/png' });
              const url = URL.createObjectURL(blob);
              const img = new Image();
              glTex = gl.createTexture();
              const targetTex = glTex;
              img.onload = () => {
                gl.bindTexture(gl.TEXTURE_2D, targetTex);
                gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img);
                gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
                gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
                gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
                gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
                URL.revokeObjectURL(url);
              };
              img.src = url;
              hasTexture = true;
            }
          }
        }

        loadedPrimitives.push({
          posBuf,
          normBuf,
          uvBuf,
          idxBuf,
          wireBuf,
          idxCount: indices32.length,
          wireCount: wireIndices.length,
          idxType,
          texture: glTex,
          hasTexture,
          baseColor,
        });
      }
    }

    if (isFinite(minX)) {
      const dx = maxX - minX;
      const dy = maxY - minY;
      const dz = maxZ - minZ;
      const maxSpan = Math.max(dx, dy, dz, 0.001);
      modelScale = 2.0 / maxSpan;
      modelCenter = [(minX + maxX) * 0.5, minY, (minZ + maxZ) * 0.5];
    }
  }

  // Matrix helpers (column-major)
  function mat4Perspective(fovy, aspect, near, far) {
    const f = 1.0 / Math.tan(fovy / 2);
    const nf = 1 / (near - far);
    return new Float32Array([
      f / aspect, 0, 0, 0,
      0, f, 0, 0,
      0, 0, (far + near) * nf, -1,
      0, 0, 2 * far * near * nf, 0,
    ]);
  }

  function mat4LookAt(eye, target, up) {
    let zx = eye[0] - target[0], zy = eye[1] - target[1], zz = eye[2] - target[2];
    let zLen = Math.hypot(zx, zy, zz) || 1;
    zx /= zLen; zy /= zLen; zz /= zLen;
    let xx = up[1] * zz - up[2] * zy;
    let xy = up[2] * zx - up[0] * zz;
    let xz = up[0] * zy - up[1] * zx;
    let xLen = Math.hypot(xx, xy, xz) || 1;
    xx /= xLen; xy /= xLen; xz /= xLen;
    const yx = zy * xz - zz * xy;
    const yy = zz * xx - zx * xz;
    const yz = zx * xy - zy * xx;
    return new Float32Array([
      xx, yx, zx, 0,
      xy, yy, zy, 0,
      xz, yz, zz, 0,
      -(xx * eye[0] + xy * eye[1] + xz * eye[2]),
      -(yx * eye[0] + yy * eye[1] + yz * eye[2]),
      -(zx * eye[0] + zy * eye[1] + zz * eye[2]),
      1,
    ]);
  }

  function mat4Mul(a, b) {
    const out = new Float32Array(16);
    for (let c = 0; c < 4; c++) {
      for (let r = 0; r < 4; r++) {
        out[c * 4 + r] =
          a[0 * 4 + r] * b[c * 4 + 0] +
          a[1 * 4 + r] * b[c * 4 + 1] +
          a[2 * 4 + r] * b[c * 4 + 2] +
          a[3 * 4 + r] * b[c * 4 + 3];
      }
    }
    return out;
  }

  function mat4TransformModel(scale, center) {
    // Translates model bottom-center to (0, floorY, 0) and scales uniformly
    const tx = -center[0] * scale;
    const ty = floorY - center[1] * scale + 0.01;
    const tz = -center[2] * scale;
    return new Float32Array([
      scale, 0, 0, 0,
      0, scale, 0, 0,
      0, 0, scale, 0,
      tx, ty, tz, 1,
    ]);
  }

  function resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const w = Math.floor(canvas.clientWidth * dpr);
    const h = Math.floor(canvas.clientHeight * dpr);
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
    }
  }

  function render() {
    resize();
    gl.viewport(0, 0, canvas.width, canvas.height);
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    gl.enable(gl.DEPTH_TEST);
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);

    if (autoSpin && pointers.size === 0) {
      cam.targetAz += 0.0045;
    }

    cam.azimuth += (cam.targetAz - cam.azimuth) * 0.16;
    cam.elevation += (cam.targetEl - cam.elevation) * 0.16;
    cam.distance += (cam.targetDist - cam.distance) * 0.16;

    const cosEl = Math.cos(cam.elevation);
    const eye = [
      cam.distance * cosEl * Math.sin(cam.azimuth),
      cam.distance * Math.sin(cam.elevation) + 0.15,
      cam.distance * cosEl * Math.cos(cam.azimuth),
    ];
    const target = [0, -0.05, 0];
    const aspect = canvas.width / Math.max(1, canvas.height);
    const proj = mat4Perspective(0.72, aspect, 0.1, 40.0);
    const view = mat4LookAt(eye, target, [0, 1, 0]);
    const vp = mat4Mul(proj, view);

    // Draw floor studio grid
    gl.useProgram(gridProg);
    gl.uniformMatrix4fv(gl.getUniformLocation(gridProg, 'uMvp'), false, vp);
    const gPosLoc = gl.getAttribLocation(gridProg, 'aPos');
    gl.bindBuffer(gl.ARRAY_BUFFER, gridPosBuf);
    gl.enableVertexAttribArray(gPosLoc);
    gl.vertexAttribPointer(gPosLoc, 3, gl.FLOAT, false, 0, 0);

    const gColLoc = gl.getAttribLocation(gridProg, 'aCol');
    gl.bindBuffer(gl.ARRAY_BUFFER, gridColBuf);
    gl.enableVertexAttribArray(gColLoc);
    gl.vertexAttribPointer(gColLoc, 4, gl.FLOAT, false, 0, 0);
    gl.drawArrays(gl.LINES, 0, gridLineCount);

    // Draw reconstructed car mesh
    if (loadedPrimitives.length > 0) {
      gl.useProgram(meshProg);
      const modelMat = mat4TransformModel(modelScale, modelCenter);
      const mvp = mat4Mul(vp, modelMat);
      gl.uniformMatrix4fv(gl.getUniformLocation(meshProg, 'uMvp'), false, mvp);
      gl.uniformMatrix4fv(gl.getUniformLocation(meshProg, 'uModel'), false, modelMat);
      gl.uniform3fv(gl.getUniformLocation(meshProg, 'uCamPos'), new Float32Array(eye));
      gl.uniform1f(gl.getUniformLocation(meshProg, 'uReflectivity'), reflectivity);
      gl.uniform1i(gl.getUniformLocation(meshProg, 'uShadingMode'), shadingMode);

      const posLoc = gl.getAttribLocation(meshProg, 'aPos');
      const normLoc = gl.getAttribLocation(meshProg, 'aNorm');
      const uvLoc = gl.getAttribLocation(meshProg, 'aUv');

      for (const p of loadedPrimitives) {
        gl.bindBuffer(gl.ARRAY_BUFFER, p.posBuf);
        gl.enableVertexAttribArray(posLoc);
        gl.vertexAttribPointer(posLoc, 3, gl.FLOAT, false, 0, 0);

        gl.bindBuffer(gl.ARRAY_BUFFER, p.normBuf);
        gl.enableVertexAttribArray(normLoc);
        gl.vertexAttribPointer(normLoc, 3, gl.FLOAT, false, 0, 0);

        gl.bindBuffer(gl.ARRAY_BUFFER, p.uvBuf);
        gl.enableVertexAttribArray(uvLoc);
        gl.vertexAttribPointer(uvLoc, 2, gl.FLOAT, false, 0, 0);

        gl.uniform1i(gl.getUniformLocation(meshProg, 'uHasTexture'), p.hasTexture ? 1 : 0);
        gl.uniform4fv(gl.getUniformLocation(meshProg, 'uBaseColor'), new Float32Array(p.baseColor));
        if (p.hasTexture && p.texture) {
          gl.activeTexture(gl.TEXTURE0);
          gl.bindTexture(gl.TEXTURE_2D, p.texture);
          gl.uniform1i(gl.getUniformLocation(meshProg, 'uTex'), 0);
        }

        if (shadingMode === 2) {
          gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, p.wireBuf);
          gl.drawElements(gl.LINES, p.wireCount, p.idxType, 0);
        } else {
          gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, p.idxBuf);
          gl.drawElements(gl.TRIANGLES, p.idxCount, p.idxType, 0);
        }
      }
    }

    requestAnimationFrame(render);
  }

  requestAnimationFrame(render);

  // Public API invoked from Android Compose WebView
  window.setShadingMode = function (modeIndex) {
    shadingMode = modeIndex;
  };
  window.setReflectivity = function (val) {
    reflectivity = Math.max(0, Math.min(1, Number(val) || 0));
  };
  window.setAutoSpin = function (enabled) {
    autoSpin = !!enabled;
  };
  window.resetCamera = function () {
    cam.targetAz = 0.62;
    cam.targetEl = 0.34;
    cam.targetDist = 3.1;
  };
  window.loadPendingGlbFromBridge = function () {
    if (!window.AutoMeshBridge) return;
    const totalLen = window.AutoMeshBridge.getGlbLength();
    if (totalLen <= 0) return;
    const chunkSize = 262144; // 256KB chunks safe for JNI
    let b64 = '';
    for (let off = 0; off < totalLen; off += chunkSize) {
      b64 += window.AutoMeshBridge.getGlbBase64Chunk(off, Math.min(chunkSize, totalLen - off));
    }
    const binStr = atob(b64);
    const bytes = new Uint8Array(binStr.length);
    for (let i = 0; i < binStr.length; i++) {
      bytes[i] = binStr.charCodeAt(i);
    }
    loadGlbArrayBuffer(bytes.buffer);
  };
  window.loadGlbBase64 = function (b64) {
    const binStr = atob(b64);
    const bytes = new Uint8Array(binStr.length);
    for (let i = 0; i < binStr.length; i++) {
      bytes[i] = binStr.charCodeAt(i);
    }
    loadGlbArrayBuffer(bytes.buffer);
  };
})();
