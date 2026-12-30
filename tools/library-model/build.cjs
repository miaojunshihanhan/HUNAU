// 用 Three.js 0.180.0 (MIT) 离线构建，客户端直接读取网格。
// npm install --no-save three@0.180.0 后运行 node build.cjs。
const THREE = require("three")
const fs = require("node:fs")
const path = require("node:path")
const vertices = [], wood=0x80482b
const stone=0xe7d9c2, white=0xfff8e7, glass=0x116280, dark=0x123a50, steel=0x80a6ae, sand=0xbca98e
const lawn=0x88a94b, leaf=0x527d3a, paver=0xdad6c8
function add(g,x,y,z,color,angle=0) {
  g.rotateY(angle).translate(x,y,z)
  const mesh = g.index ? g.toNonIndexed() : g
  const pos=mesh.attributes.position, n=mesh.attributes.normal
  for(let i=0;i<pos.count;i++) {
    vertices.push(pos.getX(i),pos.getY(i),pos.getZ(i),n.getX(i),n.getY(i),n.getZ(i),
      ...[16,8,0].map(k=>(color>>k&255)/255),color===glass?1:color===wood?2:0)
  }
}
function box(x,y,z,w,h,d,c,a=0) { add(new THREE.BoxGeometry(w,h,d),x,y,z,c,a) }
function post(x,y,z,r,h,c) { add(new THREE.CylinderGeometry(r,r,h,12),x,y,z,c) }
function shrub(x,y,z,r,c=leaf) { add(new THREE.IcosahedronGeometry(r,0),x,y,z,c) }
// 中轴、后立面和两侧的楼梯间。正门朝 +Z，屋顶高度取自照片比例。
box(0,-1,0,130,2,78,paver)
// 平直背面朝 -Z，从室外看 +X 在左。主体退至 -23，留出门厅和右侧架空廊。
box(0,11.99,-6.5,112,23.98,33,stone)
const blue=0x218eb8, frame=0x27536b, granite=0xd2ceca, brick=0xb28f84
for(const s of [-1,1]){
  box(s*54.25,11.99,-25.5,3.5,23.98,5,stone)
  for(let i=0;i<4;i++) box(s*56.1,3.4+6*i,-10,.6,3.8,35,glass)
  box(s*52,13,-22,9,26,14,stone)
  box(s*52,26,-22,8,.4,13,lawn)
  box(s*40,24.3,-10,19,.6,14,lawn)
  for(let i=0;i<6;i++) shrub(s*(33+i*2.5),25,-14,1.2,i%2?leaf:lawn)
}
// 玻璃窗带上缘压暗，浅色挑檐上留横向开口。
function ribbon(x,width,bottom,top,z){
  const h=top-bottom
  box(x,bottom+h/2,(z-22.9)/2,width,h,-22.9-z,dark)
  box(x,bottom+h*.37,z-.04,width,h*.74,.1,blue)
  const n=Math.round(width/1.7)
  for(let i=1;i<n;i++) box(x+width*(i/n-.5),bottom+h/2,z-.12,.07,h,.08,frame)
  box(x,bottom+h*.35,z-.12,width,.07,.08,frame)
}
function ledge(x,width,y){
  box(x,y+.65,-29,width,1.3,3.6,white)
  box(x,y+1.93,-29,width,.34,3.6,white)
  const n=Math.round(width/5)
  for(let i=0;i<=n;i++) box(x+(width-.45)*(i/n-.5),y+1.53,-30.3,.45,.46,1,white)
}
for(const s of [-1,1]){
  ribbon(s*31,34,8,15.6,-28.5)
  ledge(s*31,34,9.1)
  box(s*13.92,11.8,-26.65,.2,7.6,3.68,glass)
  for(let y of [10.5,13]) box(s*13.78,y,-26.65,.1,.09,3.68,frame)
}
ribbon(0,28,8,15.6,-24.8)
box(0,15.72,-26.5,96,.32,7,granite)
ledge(0,96,15.8)
ribbon(0,96,16.1,22,-28.5)
ledge(0,96,22)
box(0,23.86,-25.65,96,.28,5.45,stone)
// 阶顶平台、内退玻璃门和两根通高圆柱。
box(0,2,-26.5,28,4,7,granite)
box(0,6,-23.1,28,4,.3,dark)
box(0,7.91,-24,28,.28,2.1,granite)
box(0,5.8,-23.4,8,3.6,.35,sand)
box(0,5.7,-23.62,7,3.4,.14,glass)
for(let x=-3.5;x<=3.5;x+=1.75) box(x,5.7,-23.73,.09,3.4,.1,steel)
box(0,5.45,-23.8,7,.12,.08,0xb73a36)
for(const s of [-1,1]){
  post(s*5,9.8,-28.6,.66,11.6,white)
  post(s*5,15.2,-28.6,.74,.68,frame)
  post(s*5,4.4,-28.6,.8,.8,granite)
}
// 三级花池将宽阶分成三路，外侧矮墙沿坡连续上升。
for(let i=0;i<22;i++){
  const h=4*(i+1)/22
  box(0,h/2,-38.6+(i+.5)*.4,26,h,.4,i%2?granite:0xc5c1bf)
}
for(const s of [-1,1]){
  for(const [y,h,w,c] of [[2,1.8,.65,brick],[2.98,.16,.76,white]]){
    const g=new THREE.BoxGeometry(w,h,8.6)
    const p=g.attributes.position
    for(let i=0;i<p.count;i++) p.setY(i,p.getY(i)+p.getZ(i)*4/8.6)
    g.computeVertexNormals()
    add(g,s*13,y,-34.3,c)
  }
  for(let i=0;i<3;i++){
    const x=s*6.5,z=-37.1+i*2.8,y=1.7+i*1.3
    box(x,y/2,z,2.3,y,2.8,granite)
    post(x,y+.1,z,.89,.2,leaf)
    post(x,y+.58,z,.18,1.1,wood)
    shrub(x,y+1.2,z,1.1,i?0x347251:leaf)
    for(let a=0;a<6;a++) shrub(x+.77*Math.cos(a*1.047),y+.91,z+.77*Math.sin(a*1.047),.56,leaf)
  }
}
// 左侧耕读书院的红色门框，右侧为砖墙基座和开放柱廊。
ribbon(31,34,0,8,-28.7)
box(31,4.4,-28.98,34,1.45,.44,granite)
box(23,1.85,-29,5,3.7,.3,dark)
box(23,1.6,-29.18,3.5,3.2,.1,glass)
box(23,1.6,-29.26,.12,3.2,.12,steel)
for(let x of [20.5,25.5]) box(x,1.85,-29.5,.78,3.7,1.4,0xad1b35)
box(23,3.62,-29.5,5.8,.35,1.42,0xad1b35)
box(-31,2.5,-26,34,5,6,brick)
box(-31,6.5,-23.1,34,3,.3,dark)
for(let i=0;i<6;i++){
  const x=-17-i*5.5
  box(x,2,-29.05,2.1,2.35,.16,dark)
  for(let j=-2;j<=2;j++) box(x+j*.38,2,-29.16,.07,2.35,.08,steel)
  box(x,4.48,-29.05,4.95,.56,.15,glass)
  box(x,6.5,-28,.9,3,1,stone)
}
// 分段弧形幕墙，每一跨独立沿切线排列，上部两层后退形成露台。
for(const s of [-1,1]) for(let j=0;j<12;j++){
  const a=(j+.5)*.078, theta=s*a
  const x=s*(16+52*Math.sin(a)), z=52*Math.cos(a)-27
  function bay(u,y,v,w,h,d,c) {
    box(x+u*Math.cos(theta)+v*Math.sin(theta),y,z-u*Math.sin(theta)+v*Math.cos(theta),w,h,d,c,theta)
  }
  for(let k=0;k<4;k++){
    const v=k<2?0:-4, base=k*6
    // 按同一对径向边裁切内外弧，避免相邻矩形屋面重叠、闪烁或露缝。
    function arc(y,front,back,h,color){
      const g=new THREE.BoxGeometry(1,h,front-back), p=g.attributes.position
      for(let i=0;i<p.count;i++){
        const radius=52+(front+back)/2+p.getZ(i)
        p.setX(i,Math.sign(p.getX(i))*radius*Math.tan(.039))
      }
      g.computeVertexNormals()
      add(g,x+(front+back)/2*Math.sin(theta),y,z+(front+back)/2*Math.cos(theta),color,theta)
    }
    arc(base+3,v,v-16,6,stone)
    if(k===3){
      arc(12.1,-.1,-3.8,.35,sand)
      arc(24.25,-4.95,-12.45,.55,lawn)
      arc(24.45,-3.75,-4.25,.9,white)
    }
    bay(0,base+2.8,v+.05,4.13,4.55,.35,k===0?glass:dark)
    bay(0,base+3.45,v+.23,4.11,2.2,.12,j%3?0x23627b:0x28758a)
    bay(0,base+5.5,v+.18,4.23,1.3,1.15,white)
    bay(0,base+2.8,v+.34,.11,4.45,.15,steel)
    if(k===1) for(let n=0;n<3;n++) bay(0,base+3+n*.7,v+.46,4.17,.18,.34,white)
  }
  if(j%3===1) shrub(x-6*Math.sin(theta),25.2,z-6*Math.cos(theta),1.45)
  if(j===11) bay(s*1.2,12,-7,2.3,25,15,stone)
}
box(0,11.98,12,32.08,23.96,17.95,dark)
box(0,17,19,27,14,4.12,glass)
for(let y=12;y<=24;y+=2) box(0,y,21.2,27,.34,.6,white)
// 中庭盖板横跨两翼，前缘越过玻璃和水平窗楣。
box(0,25,4.2,32.6,2,35.2,white)
box(0,27,2,19,4,18,stone)
box(0,29.2,2,20,.65,19,white)
box(0,29.6,2,17,.3,16,lawn)
for(let s of [-1,1]){
  box(s*21,24.3,-2.5,9,.55,17,lawn)
  box(s*23,25.6,-5,5,2.5,4,stone)
  for(let j=0;j<3;j++) box(s*23,27,-6+j,5,.2,.55,white)
}
// 雨棚、玻璃门厅、四根独立立柱、台阶和种植池。
box(0,4,22,20,8,8,glass)
for(let i=-4;i<=4;i++) box(i*2.3,4,26.15,.2,7.9,.3,steel)
box(0,6.8,26.2,20,.65,.5,white)
for(let i=0;i<5;i++) box(0,.11+i*.21,34-i*1.6,26-i,.22+i*.42,1.8,stone)
for(let x of [-18,-14,14,18]){
  post(x,5.5,30,.67,11,white)
  post(x,.45,30,.93,.9,sand)
}
box(0,11,26,46,1.1,16,white)
box(0,11.72,26,45,.45,15.5,0x934c42)
for(let i=-3;i<=3;i++) box(i*6.5,12,26,.21,.15,15.5,0xd5aa91)
for(let s of [-1,1]) for(let i=0;i<5;i++){
  const x=s*(29+i*7), z=32-i*i*.8
  post(x,.4,z,2.9,.8,white)
  post(x,.85,z,2.65,.2,lawn)
  post(x,2.1,z,.38,3,0x73563c)
  shrub(x,4.5,z,2.7,i%2?0x749d44:0x507d3e)
}

// 顺序与两端一致。局部坐标 Y 向上，Z 朝前，座位中心间距为 1。
const chunks=[]
function end(){chunks.push(vertices.splice(0))}
end()
box(0,-.041,0,1,.08,1,0xd3cbbf)
box(0,0,0,.992,.005,.992,0xf5efe4)
end()
function setting(detail){
  const walnut=0x54291d
  box(.03,.006,.02,.88,.005,.78,0xd9cfc2)
  box(0,.39,-.19,.95,.045,.49,wood)
  box(0,.23,.27,.37,.038,.34,walnut)
  if(!detail){
    box(0,.36,.43,.37,.26,.045,walnut)
    box(0,.19,-.19,.74,.35,.34,0x714330)
    return
  }
  for(const s of [-1,1]){
    for(const t of [-1,1]){
      box(s*.414,.19,-.19+t*.19,.041,.38,.042,walnut)
      box(s*.15,.115,.27+t*.13,.029,.23,.029,walnut)
    }
    box(0,.34,-.19+s*.19,.85,.065,.026,walnut)
    box(.15*s,.36,.42,.032,.31,.033,walnut)
    box(.15*s,.09,.27,.024,.023,.27,walnut)
    box(.055*s,.365,.42,.016,.22,.018,walnut)
  }
  box(0,.495,.42,.36,.056,.037,wood)
  box(0,.285,.42,.33,.028,.028,wood)
  for(let i=0;i<6;i++)box(0,.413,-.38+.07*i,.9,.002,.004,0x985e38)
}
setting(false);end()
setting(true);end()
function wall(){box(0,.21,0,1,.42,.1,0xd8c9ad);box(0,.81,0,1,.78,.1,white)}
wall();end()
box(0,.16,0,1,.32,.12,stone)
box(0,.76,0,.98,.88,.045,0xa5d3e1)
for(let i=-1;i<=1;i++)box(i*.486,.76,0,.028,.9,.074,steel)
box(0,.32,0,1,.043,.21,white)
box(0,1.2,0,1,.04,.12,sand)
for(let i=0;i<7;i++)box(-.46+i*.034,.78,.01,.042,.81,i%2?.158:.105,i%2?0x675641:0x94825d)
end()
for(let side of [-1,1]){
  box(side*.46,.6,0,.064,1.2,.15,sand)
  box(side*.21,.58,0,.41,1.16,.049,0xb6d7d8)
  for(let t of [-1,1])box(.055*side,.53,.052*t,.02,.37,.032,0x506069)
}
box(0,1.19,0,1,.07,.16,sand)
end()
box(0,.22,0,.38,.44,.38,stone);box(0,.82,0,.38,.76,.38,white);end()
post(0,.14,0,.16,.28,0x996348);shrub(0,.44,0,.235);end()
box(0,.385,0,.99,.06,.88,wood)
for(let x of [-.43,.43])for(let z of [-.38,.38])box(x,.18,z,.04,.36,.04,0x54291d)
end()
box(0,.1,0,.45,.2,.45,sand);end()
box(0,.6,0,.86,1.2,.08,0xb48c5a)
box(0,.86,0,.22,.43,.09,0xadcbd6)
box(.32,.55,0,.035,.23,.13,steel);end()
// 文件头 HUN1 + 网格数量，每块为顶点数与连续的 xyz、法线、rgb、材质 Float32。
const blocks=[Buffer.from('HUN1'),Buffer.from(new Uint32Array([chunks.length]).buffer)]
for(const chunk of chunks)blocks.push(Buffer.from(new Uint32Array([chunk.length/10]).buffer),Buffer.from(new Float32Array(chunk).buffer))
const mesh=Buffer.concat(blocks)
for(const dir of ['android/app/src/main/assets','ios/HUNAU'])
  fs.writeFileSync(path.join(__dirname,'../../apps',dir,'library.bin'),mesh)
const template=fs.readFileSync(path.join(__dirname,'preview.in'),'utf8')
fs.writeFileSync(path.join(__dirname,'viewer.html'),template.replace('MESH_BASE64',mesh.toString('base64')))
console.log(chunks.map(a=>a.length/30),mesh.length)
