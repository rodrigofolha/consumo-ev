// Gera viagens e recargas de exemplo, no mesmo formato dos arquivos do app, para testar as telas.
const fs=require('fs'); const OUT=(process.argv[2]||__dirname+'/dados'); fs.rmSync(OUT,{recursive:true,force:true}); fs.mkdirSync(OUT);
let seed=7; const rnd=()=>(seed=(seed*16807)%2147483647)/2147483647;
const iso=t=>{const d=new Date(t-3*3600e3);return d.toISOString().slice(0,19)+'-03:00'};
const Z=(y,m,d,h,mi)=>Date.UTC(y,m-1,d,h+3,mi);
const H='hora_carro,lida_em,soc_pct,autonomia_km,odometro_km,lat,lon,alt_m,evento,ligado,vel_carro_kmh,parcial1_km,parcial2_km,consumo_medio_kwh100,consumo_trajeto_kwh100';
const L={casa:[-8.0396,-34.9205],boa:[-8.0609,-34.8908],shop:[-8.1190,-34.9050],caru:[-8.2839,-35.9761],gara:[-8.8900,-36.4966],grav:[-8.2010,-35.5650]};
let odo=13920, id=0; const socs={};
function alt(rota,f){ // relevo aproximado
  const p={rc:[[0,6],[.35,70],[.48,150],[.58,430],[.66,470],[.8,480],[1,545]],cg:[[0,545],[.3,620],[.55,700],[.7,640],[1,842]],pl:[[0,9],[.5,7],[1,8]]};
  const k=rota.replace('-','') ; let q=p[k]; if(rota[0]=='-') q=q.map(([x,h])=>[1-x,h]).reverse();
  for(let i=1;i<q.length;i++) if(f<=q[i][0]){const[a,h]=q[i-1],[b,g]=q[i];return h+(g-h)*(f-a)/(b-a)} return q[q.length-1][1];}
function trip(t0,min,km,s0,s1,A,B,rota,o={}){
  const n=Math.max(3,Math.round(min/2)), rows=[H], cp=(f)=>[A[0]+(B[0]-A[0])*f+Math.sin(f*7)*.02*(km/100), A[1]+(B[1]-A[1])*f+Math.sin(f*5+1)*.015*(km/100)];
  const row=(t,s,f,ev,on)=>{const[c,d]=cp(f);rows.push([iso(t),iso(t+40e3),Math.round(s),Math.round(s*3.6),(odo+km*f).toFixed(1),c.toFixed(6),d.toFixed(6),Math.round(alt(rota,f)),ev,on,on?Math.round(km/min*60*(.8+rnd()*.4)):0,'','','',''].join(','))};
  row(t0-6*60e3,s0,0,'parado_antes',0);
  // consumo acompanha a subida
  const peso=[0]; for(let i=1;i<=n;i++){const dh=alt(rota,i/n)-alt(rota,(i-1)/n);peso.push(peso[i-1]+Math.max(-.6,km/n*.145+dh*.0045*1.0))}
  for(let i=1;i<=n;i++){const f=i/n;if(o.vao&&f>o.vao[0]&&f<o.vao[1])continue;row(t0+min*60e3*f,s0+(s1-s0)*peso[i]/peso[n],f,'andando',1)}
  row(t0+min*60e3+60e3,s1,1,'chegada',0);
  fs.writeFileSync(`${OUT}/trajeto_${iso(t0).slice(0,19).replace(/[-:]/g,'').replace('T','_')}.csv`,rows.join('\n')+'\n'); 
  if(o.gps){ // gravação GPS do celular
    const h='timestamp,tempo_s,lat,lon,precisao_m,vel_gps_kmh,altitude_m,altitude_suave_m,distancia_km,subida_acum_m,descida_acum_m,bateria_carro_pct,autonomia_carro_km,vel_carro_kmh,odometro_km,bateria_manual_pct,evento';
    const r=[h],N=min*6;for(let i=0;i<=N;i++){const f=i/N,[c,d]=cp(f);r.push([iso(t0+min*60e3*f),i*10,c.toFixed(6),d.toFixed(6),4,(km/min*60*(1+.22*Math.sin(f*60)+.1*Math.sin(f*17))).toFixed(1),'',(alt(rota,f)+4*Math.sin(f*90)).toFixed(1),(km*f*.99).toFixed(3),0,0,'','','','','',''].join(','))}
    fs.writeFileSync(`${OUT}/viagem_${iso(t0).slice(0,19).replace(/[-:]/g,'').replace('T','_')}.csv`,r.join('\n')+'\n');
  }
  odo+=km+0.0;
}
const ch=[]; const C=(t0,min,a,b,v,kwh,lug,p,auto=true)=>ch.push({id:'r'+(++id),inicio:t0,fim:t0+min*60e3,soc0:a,soc1:b,valor:v,kwh,lugar:lug,lat:p[0],lon:p[1],odo,auto});
trip(Z(2026,11,28,9,10),24,9.4,64,60,L.casa,L.shop,'pl'); trip(Z(2026,11,28,12,2),29,9.6,60,56,L.shop,L.casa,'-pl');
C(Z(2026,11,28,20,0),430,56,100,null,null,null,L.casa);
trip(Z(2026,12,11,7,35),26,7.9,100,97,L.casa,L.boa,'pl'); trip(Z(2026,12,11,18,10),41,8.1,97,93,L.boa,L.casa,'-pl');
trip(Z(2026,12,19,8,20),104,132.6,93,37,L.casa,L.caru,'rc',{gps:true,vao:[.5,.72]});
C(Z(2026,12,19,10,16),47,37,82,46.8,18.9,null,L.caru);
trip(Z(2026,12,19,11,10),92,101.3,82,39,L.caru,L.gara,'cg');
C(Z(2026,12,19,19,30),520,39,100,0,null,'Pousada',L.gara);
trip(Z(2026,12,21,14,5),88,101.1,100,65,L.gara,L.caru,'-cg'); 
C(Z(2026,12,21,15,40),30,65,88,null,null,null,L.caru);
trip(Z(2026,12,21,16,16),99,132.8,88,41,L.caru,L.casa,'-rc');
trip(Z(2026,12,28,8,30),22,9.5,71,68,L.casa,L.shop,'pl'); trip(Z(2026,12,28,11,40),6,1.4,68,67,L.shop,[-8.127,-34.901],'pl'); trip(Z(2026,12,28,13,5),27,10.2,67,38,[-8.127,-34.901],L.casa,'pl');
// corrige a última: gasto plausível
let f=fs.readdirSync(OUT).filter(x=>x.startsWith('trajeto_20261228_1305'))[0]; 
fs.writeFileSync(OUT+'/'+f, fs.readFileSync(OUT+'/'+f,'utf8').split('\n').map((l,i)=>{if(!i||!l)return l;const c=l.split(',');c[2]=Math.round(67-(67-+c[2])*4/29);return c.join(',')}).join('\n'));
fs.writeFileSync(OUT+'/recargas.json',JSON.stringify(ch));
