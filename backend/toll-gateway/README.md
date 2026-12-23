# RoadGuard toll gateway (M6)

This is the external boundary in front of the loopback-only toll verifier. It authenticates a bootstrap client token, applies a client quota, and signs the exact request body using the M5 HMAC protocol before forwarding to the local verifier.

## Security boundary

Set separate 32+ byte `ROADGUARD_CLIENT_TOKEN` and `ROADGUARD_GATEWAY_SECRET` secrets. The gateway secret is shared only with the internal verifier. The client token is a **bootstrap mechanism**, not a production multi-user identity system. Do not embed a long-lived shared client token in a public Android release.

The gateway only forwards to loopback HTTP verifier targets and refuses remote targets. Deploy TLS in a trusted reverse proxy/load balancer in front of this process.

## Built-in sign-in

Set `ROADGUARD_CLIENTS_FILE` and give every phone a key of its own. Nothing outside this machine is involved.

    node clients.js add "Name of the phone"   # prints the key once
    node clients.js list
    node clients.js remove <id>               # that key stops working at once

The file holds only a hash of each key. Each phone has its own quota. A missing or damaged file admits nobody. Do not set `ROADGUARD_CLIENT_TOKEN` or the OIDC variables at the same time; the gateway refuses to start. OIDC (`ROADGUARD_OIDC_ISSUER`, `ROADGUARD_OIDC_AUDIENCE`) stays available as an option.

The app does not send a key yet: it still needs a screen where the key is entered and stored in the Android Keystore. Until then it reports tolls as not checked.

## Remaining release blocker

Before multi-user/public release, replace the bootstrap token with the built-in sign-in above (or an OIDC provider), and move quotas to a shared atomic store. TollGuru's licensed live API contract and evidence semantics also remain to be validated independently.
