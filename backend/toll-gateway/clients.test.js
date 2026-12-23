'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const os=require('node:os');
const path=require('node:path');
const http=require('node:http');
const {addClient,removeClient,readClients,createClientValidator,main}=require('./clients');
const {createGatewayHandler,authenticatorFromEnv}=require('./server');
const secret='gateway-secret-0123456789abcdef0123456789abcdef';

const withFile=async run=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'rg-clients-'));
  try{await run(path.join(dir,'clients.json'));}finally{fs.rmSync(dir,{recursive:true,force:true});}
};

test('each phone signs in with its own key, and only a hash is stored',()=>withFile(async file=>{
  const a=addClient(file,'Phone A'),b=addClient(file,'Phone B');
  const check=createClientValidator(file);
  assert.equal(await check(a.key),a.id);
  assert.equal(await check(b.key),b.id);
  assert.notEqual(a.id,b.id);
  assert.equal(await check(a.key+'x'),null);
  const stored=fs.readFileSync(file,'utf8');
  assert.ok(!stored.includes(a.key)&&!stored.includes(b.key));
  assert.equal(await check(readClients(file)[0].keyHash),null,'a stolen hash is not a key');
}));

test('removing a phone works at once and leaves the others',()=>withFile(async file=>{
  const a=addClient(file,'Phone A'),b=addClient(file,'Phone B');
  const check=createClientValidator(file);
  assert.equal(removeClient(file,a.id),true);
  assert.equal(await check(a.key),null);
  assert.equal(await check(b.key),b.id);
  assert.equal(removeClient(file,a.id),false);
}));

test('a missing or damaged file admits nobody and is not overwritten',()=>withFile(async file=>{
  const check=createClientValidator(file);
  assert.equal(await check('anything'),null);
  const a=addClient(file,'Phone A');
  for(const bad of ['','{','{}','{"clients":[{"id":"x","name":"n","keyHash":""}]}']){
    fs.writeFileSync(file,bad);
    assert.equal(await check(a.key),null);
    assert.throws(()=>addClient(file,'Phone B'));
    assert.equal(fs.readFileSync(file,'utf8'),bad);
  }
}));

test('the command line adds, lists without keys, and removes',()=>withFile(async file=>{
  const lines=[];const say=l=>lines.push(l);
  main(['add','Phone A'],file,say);
  const key=lines[0].split('\n')[1];
  const id=await createClientValidator(file)(key);
  assert.ok(id);
  main(['list'],file,say);
  assert.ok(lines[1].includes('Phone A')&&!lines[1].includes(key));
  main(['remove',id],file,say);
  assert.equal(await createClientValidator(file)(key),null);
  assert.throws(()=>main(['add','  '],file,say));
  assert.throws(()=>main(['remove',id],file,say));
  assert.throws(()=>main(['add','x'],undefined,say));
}));

test('the gateway needs no outside provider, and one phone cannot use up another\'s quota',()=>withFile(async file=>{
  const a=addClient(file,'Phone A'),b=addClient(file,'Phone B');
  const subjects=[];
  const handler=createGatewayHandler({gatewaySecret:secret,verifierUrl:'http://127.0.0.1:8080/v1/tolls/verify',
    maxPerClientPerMinute:1,authenticate:authenticatorFromEnv({ROADGUARD_CLIENTS_FILE:file}),
    fetchImpl:async(_url,init)=>{subjects.push(init.headers['x-roadguard-subject']);
      return {status:200,text:async()=>'{"status":"verified_zero"}'};}});
  const server=http.createServer(handler);
  await new Promise(r=>server.listen(0,'127.0.0.1',r));
  try{
    const send=async key=>(await fetch(`http://127.0.0.1:${server.address().port}/v1/tolls/verify`,
      {method:'POST',headers:key?{authorization:`Bearer ${key}`}:{},body:'{"geometry":[]}'})).status;
    assert.equal(await send(null),401);
    assert.equal(await send('wrong'),401);
    assert.equal(await send(a.key),200);
    assert.equal(await send(a.key),429);
    assert.equal(await send(b.key),200);
    removeClient(file,b.id);
    assert.equal(await send(b.key),401);
    assert.deepEqual(subjects,[a.id,b.id]);
  }finally{server.close();}
}));

test('one way to sign in at a time',()=>{
  assert.equal(authenticatorFromEnv({}),null);
  assert.equal(typeof authenticatorFromEnv({ROADGUARD_OIDC_ISSUER:'https://id.example',ROADGUARD_OIDC_AUDIENCE:'rg'}),'function');
  assert.throws(()=>authenticatorFromEnv({ROADGUARD_OIDC_ISSUER:'https://id.example'}));
  assert.throws(()=>authenticatorFromEnv({ROADGUARD_CLIENTS_FILE:'c.json',ROADGUARD_OIDC_ISSUER:'https://id.example',ROADGUARD_OIDC_AUDIENCE:'rg'}));
  assert.throws(()=>authenticatorFromEnv({ROADGUARD_CLIENTS_FILE:'c.json',ROADGUARD_CLIENT_TOKEN:'t'}));
});
