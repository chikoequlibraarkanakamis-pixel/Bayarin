/* ===== Laporan PDF pengeluaran / pemasukan per periode (tanpa library) ===== */
let LP={ty:'out',a:'',b:''};
function lapSh(){if(LP.k!=='')lapPre(LP.k||'ini',1);lapDraw()} // k='' = tanggal diisi manual
function lapPre(k,quiet){const n=new Date(),y=n.getFullYear(),m=n.getMonth(),f=(y,m,d)=>ymd(new Date(y,m,d));
  LP.k=k;
  const s=S.msd||1,c=n.getDate()>=s?m:m-1; // ikut "Tanggal mulai bulan"
  [LP.a,LP.b]=k=='ini'?[f(y,c,s),f(y,c+1,s-1)]:k=='lalu'?[f(y,c-1,s),f(y,c,s-1)]:k=='thn'?[f(y,0,1),f(y,11,31)]:[S.tx.reduce((x,t)=>t.d<x?t.d:x,today()),S.tx.reduce((x,t)=>t.d>x?t.d:x,today())];
  if(!quiet)lapDraw()}
function lapDraw(){const chip=(l,js,on)=>`<button class="${on?'on':''}" onclick="${js}">${l}</button>`;
  sheet(`<h1>Laporan PDF</h1><div class="seg">${[['out','Pengeluaran'],['in','Pemasukan'],['all','Keduanya']].map(x=>chip(x[1],`LP.ty='${x[0]}';lapDraw()`,LP.ty==x[0])).join('')}</div>
<div class="chips" style="flex-wrap:wrap">${[['ini','Bulan ini'],['lalu','Bulan lalu'],['thn','Tahun ini'],['semua','Semua']].map(x=>chip(x[1],`lapPre('${x[0]}')`)).join('')}</div>
<label>Dari tanggal</label><input type="date" value="${LP.a}" onchange="LP.a=this.value;LP.k=''"><label>Sampai tanggal</label><input type="date" value="${LP.b}" onchange="LP.b=this.value;LP.k=''"><br><br>
<button class="btn" onclick="lapBuat(0)">Unduh PDF</button>${window.pdfShare?'<br><br><button class="btn g" onclick="lapBuat(1)">Bagikan PDF</button>':''}`)}
function lapBuat(share){const{ty,a,b}=LP;if(!a||!b||a>b)return toast('Periksa lagi tanggalnya');
  const q=S.tx.filter(t=>t.t!='mv'&&(ty=='all'||t.t==ty)&&t.d>=a&&t.d<=b).sort((x,y)=>x.d.localeCompare(y.d)||x.id-y.id);
  if(!q.length)return toast('Tidak ada transaksi di periode ini');
  const blob=lapPdf(q,ty,a,b),name=`bayarin-${{out:'pengeluaran',in:'pemasukan',all:'keuangan'}[ty]}-${a}-sd-${b}.pdf`;
  share?pdfShare(name,blob):dlLink(name,blob)}
function lapPdf(q,ty,a,b){const W=595,H=842,M=40,pages=[];let c,x,y;
  const tgl=d=>new Date(d+'T00:00').toLocaleDateString('id-ID',{day:'numeric',month:'short',year:'numeric'});
  const kat0=t=>t.did?'Utang piutang':t.t=='in'?t.src||'Pemasukan':(cat(t.env)||{}).n||'Lainnya';
  const kat=t=>window.tr?tr(kat0(t)):kat0(t);
  const text=(s,px,size,o={})=>{x.font=`${o.bold?'bold ':''}${size}px sans-serif`;x.fillStyle=o.color||'#13211e';x.textAlign=o.right?'right':'left';
    s=String(window.tr?tr(s):s);if(o.max&&x.measureText(s).width>o.max){while(s&&x.measureText(s+'…').width>o.max)s=s.slice(0,-1);s+='…'}x.fillText(s,px,y)};
  const line=()=>{x.fillStyle='#d5dfda';x.fillRect(M,y+6,W-2*M,.7)};
  const page=()=>{c=document.createElement('canvas');c.width=W*2;c.height=H*2;pages.push(c);x=c.getContext('2d');x.scale(2,2);x.fillStyle='#fff';x.fillRect(0,0,W,H);y=M+10};
  const need=h=>{if(y+h>H-M)page()};
  const head=t=>{need(60);y+=28;text(t,M,13,{bold:1});y+=4;line()};
  const row=(l,r,o)=>{need(20);y+=18;text(l,M,10,{max:360,...o});text(r,W-M,10,{right:1,...o});line()};
  page();
  text('Bayarin · Laporan '+{out:'Pengeluaran',in:'Pemasukan',all:'Keuangan'}[ty],M,18,{bold:1});y+=18;
  text(`Periode ${tgl(a)} – ${tgl(b)}`,M,10,{color:'#6b7c77'});
  const main=q.filter(t=>cnt(t)),other=q.filter(t=>!cnt(t)),sum=l=>l.reduce((s,t)=>s+t.p,0);
  const tIn=sum(main.filter(t=>t.t=='in')),tOut=sum(main.filter(t=>t.t=='out'));
  head('Ringkasan');
  if(ty!='out')row('Total pemasukan',fP(tIn),{bold:1});
  if(ty!='in')row('Total pengeluaran',fP(tOut),{bold:1});
  if(ty=='all')row('Selisih',fP(tIn-tOut),{bold:1});
  for(const[k,title]of[['out','Pengeluaran'],['in','Pemasukan']]){const l=main.filter(t=>t.t==k);if(!l.length)continue;
    const g={};l.forEach(t=>g[kat(t)]=(g[kat(t)]||0)+t.p);
    head(title+' per '+(k=='out'?'kategori':'sumber'));
    Object.entries(g).sort((m,n)=>n[1]-m[1]).forEach(([n,v])=>row(`${n} (${Math.round(v/sum(l)*100)}%)`,fP(v)))}
  const list=(title,l)=>{if(!l.length)return;head(title);
    l.forEach(t=>row(`${tgl(t.d)}  ·  ${kat(t)}${t.note?'  ·  '+t.note.replace(/\s+/g,' '):''}`,(t.t=='in'?'+':'-')+fP(t.p)))};
  list('Rincian pengeluaran',main.filter(t=>t.t=='out'));
  list('Rincian pemasukan',main.filter(t=>t.t=='in'));
  list('Di luar total (utang piutang, pinjaman, dll.)',other);
  pages.forEach((p,i)=>{c=p;x=p.getContext('2d');y=H-20;text(`Halaman ${i+1} dari ${pages.length}`,W-M,8,{right:1,color:'#6b7c77'})});
  return jpgPdf(pages,W,H)}
/* bungkus tiap halaman (gambar JPEG) menjadi file PDF */
function jpgPdf(pages,W,H){const parts=[],off=[];let len=0;
  const put=s=>{const u=typeof s=='string'?new TextEncoder().encode(s):s;parts.push(u);len+=u.length};
  const obj=(n,dict,data)=>{off[n]=len;put(`${n} 0 obj\n${dict}\n`);if(data){put('stream\n');put(data);put('\nendstream\n')}put('endobj\n')};
  put('%PDF-1.4\n');
  obj(1,'<</Type/Catalog/Pages 2 0 R>>');
  obj(2,`<</Type/Pages/Count ${pages.length}/Kids[${pages.map((_,i)=>3+i*3+' 0 R').join(' ')}]>>`);
  pages.forEach((c,i)=>{const n=3+i*3,img=Uint8Array.from(atob(c.toDataURL('image/jpeg',.9).split(',')[1]),ch=>ch.charCodeAt(0)),cmd=`q ${W} 0 0 ${H} 0 0 cm /I Do Q`;
    obj(n,`<</Type/Page/Parent 2 0 R/MediaBox[0 0 ${W} ${H}]/Resources<</XObject<</I ${n+2} 0 R>>>>/Contents ${n+1} 0 R>>`);
    obj(n+1,`<</Length ${cmd.length}>>`,cmd);
    obj(n+2,`<</Type/XObject/Subtype/Image/Width ${c.width}/Height ${c.height}/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${img.length}>>`,img)});
  const xref=len,N=off.length;
  put(`xref\n0 ${N}\n0000000000 65535 f \n`+off.slice(1).map(o=>String(o).padStart(10,'0')+' 00000 n \n').join('')+`trailer\n<</Size ${N}/Root 1 0 R>>\nstartxref\n${xref}\n%%EOF`);
  return new Blob(parts,{type:'application/pdf'})}
