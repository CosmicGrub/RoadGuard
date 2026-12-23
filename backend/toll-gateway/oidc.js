'use strict';
const { createPublicKey, verify, createHash } = require('node:crypto');

const UNKNOWN_KEY_WAIT_MS=30000;
const FAILED_LOAD_WAIT_MS=5000;

function b64json(part) {
  return JSON.parse(Buffer.from(part, 'base64url').toString('utf8'));
}

function createOidcValidator({issuer,audience,fetchImpl=fetch,clock=()=>Date.now()}) {
  if (typeof issuer !== 'string' || typeof audience !== 'string' || !audience || !/^https:\/\//.test(issuer)) throw new Error('OIDC issuer and audience required');
  const base=issuer.replace(/\/$/,''); // for the discovery URL only: claims must match the issuer exactly
  let cache=null, loading=null, retryAt=0;
  async function loadKeys() {
    const conf=await fetchImpl(base+'/.well-known/openid-configuration',{redirect:'error',signal:AbortSignal.timeout(5000)});
    if(!conf.ok) return;
    const discovery=await conf.json();
    if(discovery.issuer!==issuer || typeof discovery.jwks_uri!=='string') return;
    const jwksUrl=new URL(discovery.jwks_uri);
    if(jwksUrl.protocol!=='https:' || jwksUrl.username || jwksUrl.password) return;
    const response=await fetchImpl(jwksUrl.href,{redirect:'error',signal:AbortSignal.timeout(5000)});
    if(!response.ok) return;
    const keys=(await response.json()).keys;
    if(!Array.isArray(keys) || keys.length>100) return;
    cache={keys,expires:clock()+300000};
    retryAt=clock()+UNKNOWN_KEY_WAIT_MS;
  }
  // The key ID is read before the signature is checked, so anyone can choose it. Callers share one
  // request, and the provider is asked again only after a wait: a rotated key is picked up within it.
  function refreshKeys() {
    if(loading) return loading;
    if(clock()<retryAt) return null;
    retryAt=clock()+FAILED_LOAD_WAIT_MS;
    loading=loadKeys().finally(()=>{loading=null;});
    return loading;
  }
  return async function validate(token) {
    if (typeof token !== 'string' || token.length > 8192) return null;
    const parts=token.split('.');
    if(parts.length!==3) return null;
    let header,payload;
    try {header=b64json(parts[0]);payload=b64json(parts[1]);}catch{return null;}
    if(!header || !payload || typeof header!=='object' || typeof payload!=='object') return null;
    if(header.alg!=='RS256' || typeof header.kid!=='string' || !header.kid || header.kid.length>256) return null;
    const now=Math.floor(clock()/1000);
    if(payload.exp!==undefined && payload.iat!==undefined && payload.exp-payload.iat>3600) return null;
    if(payload.iss!==issuer || !(payload.aud===audience || (Array.isArray(payload.aud)&&payload.aud.includes(audience))) ||
       !Number.isInteger(payload.exp) || payload.exp<=now ||
       !Number.isInteger(payload.iat) || payload.iat>now+60 ||
       typeof payload.sub!=='string' || payload.sub.length<1 || payload.sub.length>1024) return null;
    if(payload.azp!==undefined && payload.azp!==audience) return null;
    if(Array.isArray(payload.aud)&&payload.aud.length>1&&payload.azp!==audience) return null;
    if(payload.nbf!==undefined&&(!Number.isInteger(payload.nbf)||payload.nbf>now+60)) return null;
    const fresh=()=>cache!==null&&cache.expires>clock();
    if(!fresh() || !cache.keys.some(k=>k.kid===header.kid)) await refreshKeys();
    if(!fresh()) return null;
    const jwk=cache.keys.find(k=>k.kid===header.kid&&k.kty==='RSA'&&(k.alg===undefined||k.alg==='RS256')&&(k.use===undefined||k.use==='sig'));
    if(!jwk) return null;
    try {
      const key=createPublicKey({key:jwk,format:'jwk'});
      if(!verify('RSA-SHA256',Buffer.from(parts[0]+'.'+parts[1]),key,Buffer.from(parts[2],'base64url'))) return null;
    }catch{return null;}
    return createHash('sha256').update(issuer+'\n'+payload.sub).digest('base64url');
  };
}
module.exports={createOidcValidator};
