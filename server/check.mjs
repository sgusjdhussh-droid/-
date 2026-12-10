// Prove the exported-server shape works: import it, then drive it with listen(0).
process.env.ALLOW_MEMORY_FALLBACK='true';
process.env.NODE_ENV='production';
const t=Date.now();
const srv=(await import('./server.mjs')).default;
console.log('imported in', Date.now()-t,'ms; listening=',srv.listening);
srv.listen(0,'127.0.0.1',async()=>{
  const p=srv.address().port;
  const r=await fetch(`http://127.0.0.1:${p}/health`);
  console.log('health',r.status,JSON.stringify(await r.json()).slice(0,120));
  const s=await fetch(`http://127.0.0.1:${p}/api/session`,{method:'POST',headers:{'content-type':'application/json'},body:'{}'});
  const j=await s.json();
  console.log('session',s.status,'token?',!!j.token,'deviceSecret?',!!j.deviceSecret);
  const WS=(await import('ws')).default;
  const ws=new WS(`ws://127.0.0.1:${p}/ws`,['hamama',j.token]);
  ws.on('open',()=>{console.log('WS OPEN'); ws.close(); srv.close(()=>process.exit(0));});
  ws.on('error',(e)=>{console.log('WS ERR',e.message); process.exit(1);});
});
