// 生成 Vibe Lab 发布所需图片素材（纯 Node，无第三方依赖）
const fs = require('fs'), zlib = require('zlib'), path = require('path');
const OUT = __dirname;

function crc32(buf) {
  let c = ~0;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ (0xEDB88320 & -(c & 1));
  }
  return (~c) >>> 0;
}
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const t = Buffer.from(type, 'ascii');
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(Buffer.concat([t, data])));
  return Buffer.concat([len, t, data, crc]);
}
function writePNG(file, w, h, pixelFn) {
  const raw = Buffer.alloc(h * (w * 4 + 1));
  for (let y = 0; y < h; y++) {
    const rowStart = y * (w * 4 + 1);
    raw[rowStart] = 0; // filter none
    for (let x = 0; x < w; x++) {
      const [r, g, b] = pixelFn(x, y, w, h);
      const p = rowStart + 1 + x * 4;
      raw[p] = r; raw[p+1] = g; raw[p+2] = b; raw[p+3] = 255;
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4);
  ihdr[8] = 8; ihdr[9] = 6; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  const png = Buffer.concat([
    Buffer.from([137,80,78,71,13,10,26,10]),
    chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw, {level: 9})),
    chunk('IEND', Buffer.alloc(0))
  ]);
  fs.writeFileSync(path.join(OUT, file), png);
  console.log(file, w+'x'+h, (png.length/1024).toFixed(0)+'KB');
}

// 棋盘格背景 + 塔 + 路径的抽象视觉
function scene(x, y, w, h) {
  const cell = Math.max(24, Math.floor(w / 16));
  const gx = Math.floor(x / cell), gy = Math.floor(y / cell);
  const checker = (gx + gy) % 2;
  // 路径行 y≈6 附近
  const pathRow = Math.floor(h * 0.5 / cell);
  let base = checker ? [30,45,62] : [34,50,68];
  if (gy === pathRow) base = [44,66,88];
  // 起点绿 / 终点红
  if (gx === 0 && Math.abs(gy - pathRow) <= 1) base = [74,222,128];
  if (gx === 15 && Math.abs(gy - pathRow) <= 1) base = [255,107,107];
  // 几个塔（彩色方块）
  const towers = [[3,3,'#7ee0a1'],[5,4,'#ffd166'],[7,3,'#ff8fa3'],[10,5,'#a78bfa'],[12,4,'#7ee0a1']];
  for (const [tx,ty,col] of towers) {
    if (gx === tx && gy === ty) {
      const inx = x % cell, iny = y % cell;
      if (inx > cell*0.2 && inx < cell*0.8 && iny > cell*0.2 && iny < cell*0.8) {
        base = [parseInt(col.slice(1,3),16), parseInt(col.slice(3,5),16), parseInt(col.slice(5,7),16)];
      }
    }
  }
  return base;
}
// 带标题栏的版本（横幅/详情）
function withTitle(x, y, w, h, title) {
  const titleH = Math.floor(h * 0.18);
  if (y < titleH) {
    const t = y / titleH;
    const g = Math.floor(40 + t*30);
    return [16, g, 40+g];
  }
  return scene(x, y - titleH, w, h - titleH);
}

writePNG('icon.png', 1024, 1024, (x,y,w,h) => scene(x,y,w,h));
writePNG('landscape.png', 2560, 1440, (x,y,w,h) => withTitle(x,y,w,h,''));
for (let i = 1; i <= 3; i++) {
  writePNG('detail_'+i+'.png', 2560, 1440, (x,y,w,h) => withTitle(x,y,w,h,''));
}
console.log('done');
