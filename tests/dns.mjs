import dgram from 'node:dgram'
import net from 'node:net'
import {randomInt} from 'node:crypto'
import {performance} from 'node:perf_hooks'
import {setTimeout as delay} from 'node:timers/promises'

const [host,portText,kind='basic',repeat='1',rate='2'] = process.argv.slice(2)
const port = Number(portText), count = Number(repeat), qps = Number(rate)
const family = net.isIP(host)
if (!(family === 4 && /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)/.test(host)
    || family === 6 && /^(f[cd]|::1$)/i.test(host)) || ![53,8053].includes(port)
    || !['basic','engine','load','pair'].includes(kind) || !Number.isInteger(count) || count < 1 || count > 1000
    || !(qps > 0 && qps <= 20)) throw Error('Expected local test IP, port 53/8053 and controlled mode')

function request(name) {
  const b = Buffer.from([0,0,1,0,0,1,0,0,0,0,0,0,...name.split('.').flatMap(s=>[s.length,...Buffer.from(s)]),0,0,1,0,1])
  b.writeUInt16BE(randomInt(65536))
  return b
}
function readAnswer(msg,q) {
  if (msg.length < q.length || msg.readUInt16BE() !== q.readUInt16BE() || !(msg[2]&128)
      || (msg[2]&2) || msg[3]&15 || msg.readUInt16BE(4)!==1 || msg.readUInt16BE(6) < 1
      || !msg.subarray(12,q.length).equals(q.subarray(12))) throw Error('invalid DNS answer')
  let i=q.length
  for(let n=0;n<msg.readUInt16BE(6);n++){
    while(msg[i] && msg[i]<64) i+=1+msg[i]
    i+=msg[i]===0 ? 1 : 2
    const type=msg.readUInt16BE(i), cls=msg.readUInt16BE(i+2), size=msg.readUInt16BE(i+8)
    i+=10
    if(i+size>msg.length) throw Error('truncated response')
    if(type===1 && cls===1 && size===4) return Array.from(msg.subarray(i,i+4)).join('.')
    i+=size
  }
  throw Error('missing A record')
}
async function query(proto,name) {
  const q = request(name)
  return new Promise((resolve,reject)=>{
    const tcp=proto==='tcp'
    const s=tcp ? new net.Socket() : dgram.createSocket('udp'+family)
    const timeout=setTimeout(()=>end(Error('timeout')),2500)
    function end(err,b) {
      clearTimeout(timeout)
      if(tcp) s.destroy()
      else s.close()
      if(err) return reject(err)
      try {resolve(readAnswer(b,q))} catch(e) {reject(e)}
    }
    s.once('error',end)
    if(tcp){
      let reply=Buffer.alloc(0)
      s.on('data',b=>{
        reply=Buffer.concat([reply,b])
        if(reply.length>=2 && reply.length>=2+reply.readUInt16BE(0)) end(null,reply.subarray(2))
      })
      s.connect(port,host,()=>s.write(Buffer.concat([Buffer.from([0,q.length]),q])))
    }else{
      s.once('message',b=>end(null,b))
      s.connect(port,host,()=>s.send(q))
    }
  })
}
try {
  // Record both sequential UDP timings. A preliminary check would itself be
  // the first query after a pause. Validate the first answer before repeating.
  if (kind === 'pair') {
    if (count !== 1 || qps !== 2) throw Error('A pair is one bounded measurement')
    const ms = []
    for (let n = 0; n < 2; n++) {
      const start = performance.now()
      if (await query('udp','ok.test') !== '192.0.2.42') throw Error('wrong A record')
      ms.push(Math.round((performance.now() - start) * 100) / 100)
    }
    console.log(JSON.stringify({family, port, firstUdpMs: ms[0], secondUdpMs: ms[1]}))
  } else {
    const cases = [['ok.test','192.0.2.42']]
    if(kind==='engine') cases.push(['blocked.test','0.0.0.0'],['example.org',null])
    if(kind==='load' && await query('udp','ok.test')!=='192.0.2.42') throw Error('not a test endpoint')
    for(const [name,wanted] of cases) for(const proto of ['udp','tcp']){
      const times=[]
      let lastError
      for(let i=0;i<count;i++){
        const start=performance.now()
        try {
          const ip=await query(proto,name)
          if(wanted ? ip!==wanted : ip==='0.0.0.0') throw Error('wrong A record')
          times.push(performance.now()-start)
        } catch(e) {lastError=/^E[A-Z_]{1,28}$/.test(e.code ?? '') ? e.code : 'QUERY_FAILED'; process.exitCode=1}
        if(i+1<count) await delay(Math.max(0,1000/qps-(performance.now()-start)))
      }
      times.sort((a,b)=>a-b)
      const ms=v=>v==null?null:Math.round(v*100)/100
      const p=n=>ms(times[Math.ceil(times.length*n)-1])
      console.log(JSON.stringify({name,proto,family,port,count,passed:times.length,
        meanMs:times.length ? ms(times.reduce((a,b)=>a+b)/times.length):null,
        medianMs:p(.5),p95Ms:p(.95),p99Ms:p(.99),lastError}))
    }
  }
} catch (error) {
  const code = /^E[A-Z_]{1,28}$/.test(error.code ?? '') ? error.code : 'CHECK_FAILED'
  console.error('DNS verification failed', code)
  process.exitCode = 1
}
