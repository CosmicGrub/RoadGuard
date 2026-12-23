'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const {generateKeyPairSync,sign,createHash}=require('node:crypto');
const {createOidcValidator}=require('./oidc');
const {privateKey,publicKey}=generateKeyPairSync('rsa',{modulusLength:2048});
const jwk={...publicKey.export({format:'jwk'}),kid:'test-key',alg:'RS256',use:'sig'};
const issuer='https://id.example.test';
const audience='roadguard-mobile';
const now=1_800_000_000;
function jwt(payload,header={alg:'RS256',kid:'test-key',typ:'JWT'}){
 const a=Buffer.from(JSON.stringify(header)).toString('base64url');
 const b=Buffer.from(JSON.stringify(payload)).toString('base64url');
 return a+'.'+b+'.'+sign('RSA-SHA256',Buffer.from(a+'.'+b),privateKey).toString('base64url');
}
function claims(overrides={}){return {iss:issuer,aud:audience,sub:'driver_123',iat:now-10,exp:now+300,...overrides};}
const subjectId=sub=>createHash('sha256').update(issuer+'\n'+sub).digest('base64url');
function setup(discoveryIssuer=issuer){
 let calls=0;
 const fetchImpl=async url=>{
  calls++;
  if(url===issuer+'/.well-known/openid-configuration')return {ok:true,json:async()=>({issuer:discoveryIssuer,jwks_uri:issuer+'/keys'})};
  if(url===issuer+'/keys')return {ok:true,json:async()=>({keys:[jwk]})};
  throw Error('unexpected URL '+url);
 };
 return {validate:createOidcValidator({issuer,audience,fetchImpl,clock:()=>now*1000}),getCalls:()=>calls};
}
test('accepts correctly signed and scoped JWT and caches keys',async()=>{
 const s=setup();
 assert.equal(await s.validate(jwt(claims())),subjectId('driver_123'));
 assert.equal(await s.validate(jwt(claims())),subjectId('driver_123'));
 assert.equal(s.getCalls(),2);
});
test('rejects invalid issuer, audience, expiry, not-before, subject and algorithm',async()=>{
 const s=setup();
 for(const c of [claims({iss:'https://evil.test'}),claims({aud:'wrong'}),claims({exp:now}),claims({nbf:now+120}),claims({sub:''})])
   assert.equal(await s.validate(jwt(c)),null);
 assert.equal(await s.validate(jwt(claims(),{alg:'HS256',kid:'test-key'})),null);
});
test('rejects tampering, untrusted discovery issuer, and unknown signing key',async()=>{
 const s=setup();
 const token=jwt(claims());
 assert.equal(await s.validate(token.slice(0,-2)+'aa'),null);
 assert.equal(await setup('https://evil.test').validate(token),null);
 assert.equal(await setup().validate(jwt(claims(),{alg:'RS256',kid:'missing'})),null);
});

test('accepts provider subjects containing punctuation using stable issuer-scoped identifiers',async()=>{
 const s=setup();
 assert.equal(await s.validate(jwt(claims({sub:'auth0|driver:123.example'}))),subjectId('auth0|driver:123.example'));
});
test('accepts JWKS at a distinct trusted HTTPS discovery origin',async()=>{
 const fetchImpl=async url=>{
  if(url===issuer+'/.well-known/openid-configuration')return {ok:true,json:async()=>({issuer,jwks_uri:'https://keys.example.test/jwks'})};
  if(url==='https://keys.example.test/jwks')return {ok:true,json:async()=>({keys:[jwk]})};
  throw Error('unexpected '+url);
 };
 const validate=createOidcValidator({issuer,audience,fetchImpl,clock:()=>now*1000});
 assert.equal(await validate(jwt(claims())),subjectId('driver_123'));
});

function provider(options={}){
 const state={calls:0,time:now*1000,keys:[jwk],up:true};
 const id=options.issuer??issuer;
 const fetchImpl=async url=>{
  state.calls++;
  if(!state.up)throw Error('provider down');
  if(url===issuer+'/.well-known/openid-configuration')return {ok:true,json:async()=>({issuer:id,jwks_uri:issuer+'/keys'})};
  if(url===issuer+'/keys')return {ok:true,json:async()=>({keys:state.keys})};
  throw Error('unexpected URL '+url);
 };
 state.validate=createOidcValidator({issuer:id,audience,fetchImpl,clock:()=>state.time});
 return state;
}
const unknownKey=n=>jwt(claims(),{alg:'RS256',kid:'made-up-'+n});

test('invented key IDs cannot flood the identity provider',async()=>{
 const p=provider();
 assert.notEqual(await p.validate(jwt(claims())),null);
 for(let i=0;i<20;i++)assert.equal(await p.validate(unknownKey(i)),null);
 assert.equal(p.calls,2);
 p.time+=10_000;
 await Promise.all(Array.from({length:20},(_,i)=>p.validate(unknownKey(i))));
 assert.equal(p.calls,4);
 assert.notEqual(await p.validate(jwt(claims())),null);
});
test('simultaneous first requests share one key lookup',async()=>{
 const p=provider();
 const subjects=await Promise.all(Array.from({length:10},()=>p.validate(jwt(claims()))));
 assert.ok(subjects.every(s=>s===subjectId('driver_123')));
 assert.equal(p.calls,2);
});
test('a rotated key is picked up after the cooldown',async()=>{
 const p=provider();
 p.keys=[];
 assert.equal(await p.validate(jwt(claims())),null);
 p.keys=[null,jwk];
 assert.equal(await p.validate(jwt(claims())),null);
 p.time+=10_000;
 assert.equal(await p.validate(jwt(claims())),subjectId('driver_123'));
});
test('recovers after the provider was unreachable',async()=>{
 const p=provider();
 p.up=false;
 await assert.rejects(p.validate(jwt(claims())));
 p.up=true;p.time+=10_000;
 assert.equal(await p.validate(jwt(claims())),subjectId('driver_123'));
});
test('issuer with a trailing slash is matched exactly',async()=>{
 const p=provider({issuer:issuer+'/'});
 assert.notEqual(await p.validate(jwt(claims({iss:issuer+'/'}))),null);
 assert.equal(await p.validate(jwt(claims())),null);
});
