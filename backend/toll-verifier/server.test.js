'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { createHmac, randomBytes } = require('node:crypto');
const secret = '0123456789abcdef0123456789abcdef';
function signed(body) {
 const timestamp=String(Date.now()),nonce=randomBytes(16).toString('hex'),subject='tester';
 const signature=createHmac('sha256',secret).update(['POST','/v1/tolls/verify',subject,timestamp,nonce,body].join('\n')).digest('hex');
 return {'x-roadguard-subject':subject,'x-roadguard-timestamp':timestamp,'x-roadguard-nonce':nonce,'x-roadguard-signature':signature};
}
const { encodePolyline, validGeometry, interpretVendorResponse, requestCap, createHandler } = require('./server');

test('Google polyline example', () => {
  assert.equal(encodePolyline([[38.5, -120.2], [40.7, -120.95], [43.252, -126.453]]),
    '_p~iF~ps|U_ulLnnqC_mqNvxq`@');
});

test('geometry rejects invalid and oversized inputs', () => {
  assert.equal(validGeometry([[0, 0], [1, 1]]), true);
  assert.equal(validGeometry([[91, 0], [1, 1]]), false);
  assert.equal(validGeometry([[0, Infinity], [1, 1]]), false);
  assert.equal(validGeometry(Array(5001).fill([0, 0])), false);
});

test('only explicit boolean evidence can verify zero tolls', () => {
  assert.deepEqual(interpretVendorResponse({ route: { hasTolls: false } }), { status: 'verified_zero' });
  assert.equal(interpretVendorResponse({ route: { hasTolls: true } }).status, 'toll_detected');
  assert.equal(interpretVendorResponse({ route: { hasTolls: 'false' } }).status, 'unknown');
  assert.equal(interpretVendorResponse({ route: {} }).status, 'unknown');
  assert.equal(interpretVendorResponse({}).status, 'unknown');
});

test('HTTP boundary does not expose vendor key', async () => {
  let calls = 0;
  const handler = createHandler({
    apiKey: 'secret-test-key', gatewaySecret: secret,
    vendorUrl: 'https://vendor.example/verify',
    fetchImpl: async (url, init) => {
      calls++;
      assert.equal(init.headers['x-api-key'], 'secret-test-key');
      return { ok: true, json: async () => ({ route: { hasTolls: false } }) };
    }
  });
  const server = http.createServer(handler);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try {
    const response = await fetch(`http://127.0.0.1:${server.address().port}/v1/tolls/verify`, {
      method: 'POST', headers: { 'content-type': 'application/json', ...signed(JSON.stringify({ geometry: [[31, -97], [31.1, -97.1]] })) },
      body: JSON.stringify({ geometry: [[31, -97], [31.1, -97.1]] })
    });
    const text = await response.text();
    assert.equal(response.status, 200);
    assert.equal(JSON.parse(text).status, 'verified_zero');
    assert.equal(text.includes('secret-test-key'), false);
    assert.equal(calls, 1);
  } finally {
    server.close();
  }
});

test('unsafe upstream URL never forwards credentials', async () => {
  let calls = 0;
  const handler = createHandler({
    apiKey: 'secret', gatewaySecret: secret,
    vendorUrl: 'http://vendor.example/verify',
    fetchImpl: async () => { calls++; throw new Error('must not call'); }
  });
  const server = http.createServer(handler);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try {
    const response = await fetch(`http://127.0.0.1:${server.address().port}/v1/tolls/verify`, {
      method: 'POST', body: JSON.stringify({ geometry: [[31, -97], [32, -98]] })
    });
    assert.equal(response.status, 503);
    assert.equal(calls, 0);
  } finally { server.close(); }
});

test('malformed and null JSON produce client errors', async () => {
  const handler = createHandler({ apiKey: 'secret', gatewaySecret: secret, vendorUrl: 'https://vendor.example/verify' });
  const server = http.createServer(handler);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try {
    for (const body of ['{bad', 'null', '']) {
      const response = await fetch(`http://127.0.0.1:${server.address().port}/v1/tolls/verify`, { method: 'POST', body });
      assert.equal(response.status, 400);
    }
  } finally { server.close(); }
});

test('backend-wide cap is configurable and refuses unusable values', async () => {
  assert.equal(requestCap(undefined), undefined);
  assert.equal(requestCap(''), undefined);
  assert.equal(requestCap('600'), 600);
  for (const value of ['0', '-1', '1.5', 'many', 'Infinity']) assert.throws(() => requestCap(value));

  const attempt = async (maxRequestsPerMinute, count) => {
    const handler = createHandler({ apiKey: 'secret', gatewaySecret: secret, vendorUrl: 'https://vendor.example/verify', maxRequestsPerMinute });
    const server = http.createServer(handler);
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      let status;
      for (let i = 0; i < count; i++)
        status = (await fetch(`http://127.0.0.1:${server.address().port}/v1/tolls/verify`, { method: 'POST', body: '{}' })).status;
      return status;
    } finally { server.close(); }
  };
  assert.equal(await attempt(undefined, 31), 429);
  assert.equal(await attempt(requestCap('40'), 31), 401);
});
