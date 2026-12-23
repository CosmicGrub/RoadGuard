'use strict';

// Built-in sign-in for the toll gateway: every phone gets a key of its own, and no outside identity
// provider is needed. Only a SHA-256 of each key is stored; the keys are 256 random bits, so a hash
// cannot be guessed back into one.
//
//   ROADGUARD_CLIENTS_FILE=/path/clients.json node clients.js add "Name of the phone"
//   ROADGUARD_CLIENTS_FILE=/path/clients.json node clients.js list
//   ROADGUARD_CLIENTS_FILE=/path/clients.json node clients.js remove <id>

const fs = require('node:fs');
const { createHash, randomBytes, timingSafeEqual } = require('node:crypto');

const digest = key => createHash('sha256').update(key).digest('hex');

/** The clients in the file. Throws on anything but a well-formed file, so a damaged one admits nobody. */
function readClients(file) {
  const { clients } = JSON.parse(fs.readFileSync(file, 'utf8'));
  if (!Array.isArray(clients) || !clients.every(c => c && /^[a-f0-9]{16}$/.test(c.id) &&
      typeof c.name === 'string' && /^[a-f0-9]{64}$/.test(c.keyHash))) throw new Error('Clients file is damaged');
  return clients;
}

/** Writes beside the file and renames, so the gateway never reads half a file. */
function writeClients(file, clients) {
  const temp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(temp, JSON.stringify({ clients }, null, 2) + '\n', { mode: 0o600 });
  fs.renameSync(temp, file);
}

/** Adds a client and returns its key, which is not stored and cannot be shown again. */
function addClient(file, name) {
  const label = typeof name === 'string' ? name.trim() : '';
  if (!label || label.length > 60) throw new Error('Give the phone a name of 1 to 60 characters');
  const clients = fs.existsSync(file) ? readClients(file) : [];
  const key = 'rg_' + randomBytes(32).toString('base64url');
  const id = randomBytes(8).toString('hex');
  writeClients(file, [...clients, { id, name: label, keyHash: digest(key), createdAt: new Date().toISOString() }]);
  return { id, key };
}

function removeClient(file, id) {
  const clients = readClients(file);
  const left = clients.filter(c => c.id !== id);
  if (left.length === clients.length) return false;
  writeClients(file, left);
  return true;
}

/**
 * key -> the client's id (its quota subject), or null. The file is read on each request, so adding or
 * removing a phone works at once; a missing or damaged file admits nobody.
 */
function createClientValidator(file) {
  return async key => {
    let clients;
    try { clients = readClients(file); } catch { return null; }
    const given = Buffer.from(digest(key), 'hex');
    let found = null;
    for (const c of clients) if (timingSafeEqual(Buffer.from(c.keyHash, 'hex'), given)) found = c.id;
    return found;
  };
}

function main([command, value], file, say) {
  if (!file) throw new Error('Set ROADGUARD_CLIENTS_FILE');
  if (command === 'add') {
    const { id, key } = addClient(file, value);
    say(`Added ${id}. Its key, shown only now:\n${key}`);
  } else if (command === 'list') {
    for (const c of readClients(file)) say(`${c.id}  ${c.createdAt}  ${c.name}`);
  } else if (command === 'remove') {
    if (!removeClient(file, value)) throw new Error('No phone has that id');
    say(`Removed ${value}. Its key no longer works.`);
  } else throw new Error('Use: add <name> | list | remove <id>');
}

if (require.main === module) {
  try { main(process.argv.slice(2), process.env.ROADGUARD_CLIENTS_FILE, console.log); }
  catch (e) { console.error(e.message); process.exitCode = 1; }
}

module.exports = { addClient, removeClient, readClients, createClientValidator, main };
