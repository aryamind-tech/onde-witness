# Demo signing key

The `witness.key` and `witness.pub` files in this directory are an
ECDSA P-256 keypair generated for THIS DEMO ONLY. **Do not use this
key for production.** It is committed to the public repository.

In a real deployment you generate your own keypair:

```bash
openssl ecparam -genkey -name prime256v1 -noout -out witness.ec.key
openssl pkcs8 -topk8 -nocrypt -in witness.ec.key -out witness.key
openssl ec -in witness.key -pubout -out witness.pub
shred -u witness.ec.key
```

Production signing keys should be:

- Stored in HSM, KMS, or a secret manager — not on disk
- Backed up to durable, audited storage
- Rotated per your organisation's security policy
- Never committed to a repository
