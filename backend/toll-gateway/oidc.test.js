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

test('made-up key IDs cannot make the gateway keep asking the provider',async()=>{
 const s=setup();
 assert.equal(await s.validate(jwt(claims())),subjectId('driver_123'));
 for(let i=0;i<20;i++) assert.equal(await s.validate(jwt(claims(),{alg:'RS256',kid:'made-up-'+i})),null);
 assert.equal(s.getCalls(),2);
 assert.equal(await s.validate(jwt(claims())),subjectId('driver_123'));
});
test('callers that arrive together share one key request',async()=>{
 const s=setup();
 const got=await Promise.all(Array.from({length:10},()=>s.validate(jwt(claims()))));
 assert.deepEqual(got,Array(10).fill(subjectId('driver_123')));
 assert.equal(s.getCalls(),2);
});
test('a rotated key is accepted once the wait has passed, and a failed load is retried',async()=>{
 let t=now*1000,keys=[{...jwk,kid:'old-key'}],up=false,calls=0;
 const fetchImpl=async url=>{calls++;return url.endsWith('/keys')?{ok:true,json:async()=>({keys})}:{ok:up,json:async()=>({issuer,jwks_uri:issuer+'/keys'})};};
 const validate=createOidcValidator({issuer,audience,fetchImpl,clock:()=>t});
 const token=jwt(claims());
 assert.equal(await validate(token),null);
 up=true;
 assert.equal(await validate(token),null);
 assert.equal(calls,1);
 t+=5000;
 assert.equal(await validate(token),null);
 keys=[jwk];
 assert.equal(await validate(token),null);
 t+=30000;
 assert.equal(await validate(token),subjectId('driver_123'));
});
test('an issuer that ends in a slash is compared exactly',async()=>{
 const slashed=issuer+'/';
 const urls=[];
 const fetchImpl=async url=>{urls.push(url);return {ok:true,json:async()=>url.endsWith('/keys')?{keys:[jwk]}:{issuer:slashed,jwks_uri:issuer+'/keys'}};};
 const validate=createOidcValidator({issuer:slashed,audience,fetchImpl,clock:()=>now*1000});
 assert.notEqual(await validate(jwt(claims({iss:slashed}))),null);
 assert.equal(await validate(jwt(claims())),null);
 assert.equal(urls[0],issuer+'/.well-known/openid-configuration');
});
