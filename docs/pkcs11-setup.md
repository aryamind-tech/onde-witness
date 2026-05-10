# PKCS#11 Setup Guide for Onde Witness (D52)

This guide walks through wiring an Onde Witness to a PKCS#11 token so the producer's
private signing key never leaves a tamper-resistant boundary. Two end-to-end paths are
covered: **SoftHSM2** for development and CI, and **AWS CloudHSM** as the canonical
production sample.

The decision record is `onde/docs/SPEC_DECISIONS.md` D52; the spec section is
`onde/docs/onde_technical_spec_v3.0.md` §6.5.

---

## Prerequisites (both paths)

- Onde Witness built from `onde-witness` 0.1.0-SNAPSHOT or later.
- The Witness server JVM must have read access to the vendor PKCS#11 shared library.
- The user PIN must be exposable as an environment variable to the Witness process.
  The Witness reads it via `System.getenv(<pin_env>)`; how that env var gets populated
  is your orchestrator's responsibility (Kubernetes Secret, systemd `EnvironmentFile`,
  Docker `--env-file`, `direnv`, etc.).

---

## Path A — SoftHSM2 (development / CI)

SoftHSM2 is a software implementation of PKCS#11 distributed by the OpenDNSSEC project. It
lets you exercise the entire HSM code path on a developer laptop or CI runner without real
hardware.

### 1. Install SoftHSM2

```bash
# Debian / Ubuntu
sudo apt-get install -y softhsm2

# Fedora / RHEL
sudo dnf install -y softhsm

# macOS (Homebrew)
brew install softhsm
```

Verify:

```bash
softhsm2-util --version
ls /usr/lib/softhsm/libsofthsm2.so   # Linux
ls /opt/homebrew/lib/softhsm/libsofthsm2.so   # macOS Apple Silicon
```

### 2. Initialise a token

```bash
softhsm2-util --init-token --free \
  --label onde-witness-dev \
  --so-pin 12345678 \
  --pin 1234
```

`--free` lets SoftHSM pick the next available slot. After init, the slot is reassigned to
a stable id — find it with:

```bash
softhsm2-util --show-slots | grep -A 20 'onde-witness-dev'
```

The `Slot N` line gives the slot id you'll wire into `signing.pkcs11.slot`.

### 3. Generate a key inside the HSM

Use the Onde CLI — the private scalar is created on the token and never lives on disk:

```bash
export ONDE_PKCS11_PIN=1234
onde key gen --pkcs11 \
  --library=/usr/lib/softhsm/libsofthsm2.so \
  --slot=0 \
  --alias=onde-witness-key
```

The command prints the public key in PEM form plus the 32-byte SHA-256 fingerprint —
register the fingerprint with whatever trust store your verifiers consult.

### 4. Wire the Witness config

```yaml
identity:
  instance_id: dev-witness
  signing:
    type: pkcs11
    pkcs11:
      library: /usr/lib/softhsm/libsofthsm2.so
      slot: 0                        # whatever `--show-slots` reported
      pin_env: HSM_PIN
      key_alias: onde-witness-key
```

### 5. Launch

```bash
export HSM_PIN=1234
java -jar witness-server.jar /etc/onde-witness/config.yaml
```

The Witness performs `KeyStore.load + getKey` on startup; if anything is misconfigured
(wrong slot, wrong alias, unset env var) you get a clear `ConfigException` before the
server begins emitting events.

### 6. Verify behaviour

Run the standard Witness end-to-end happy path. The produced `.owp` file must verify
under `onde-verify` exactly as a software-signed file would — the signature bytes are
byte-identical regardless of where the key lives (D52.1).

---

## Path B — AWS CloudHSM (production sample)

The shape is the same as SoftHSM2; the differences are entirely in the vendor library
path and the AWS-specific token initialisation.

### 1. Provision the cluster + client

Follow the AWS CloudHSM Getting Started guide to:

1. Create a CloudHSM cluster.
2. Initialise it (set the Crypto Officer credentials).
3. Install the AWS CloudHSM client on the Witness host (Amazon Linux, Ubuntu, or RHEL).
4. Activate the cluster (creates the `cloudhsm-pkcs11` library at
   `/opt/cloudhsm/lib/libcloudhsm_pkcs11.so` and the legacy
   `/usr/lib/libCloudHsmPkcs11.so` symlink).
5. Create a Crypto User on the cluster — this user's password becomes the PKCS#11 PIN.

### 2. Generate a key inside the HSM

Once the client is configured, the same `onde key gen --pkcs11` command works against
CloudHSM:

```bash
export ONDE_PKCS11_PIN=<crypto-user-name>:<crypto-user-password>
onde key gen --pkcs11 \
  --library=/opt/cloudhsm/lib/libcloudhsm_pkcs11.so \
  --slot=0 \
  --alias=onde-prod-witness-key
```

CloudHSM expects the PIN in the `<username>:<password>` form. Source it from
AWS Secrets Manager via your container's IAM role and inject as the `ONDE_PKCS11_PIN`
env var (Kubernetes: `external-secrets-operator`, ECS: task-definition secrets).

### 3. Wire the Witness config

```yaml
identity:
  instance_id: prod-witness-us-east-1
  signing:
    type: pkcs11
    pkcs11:
      library: /opt/cloudhsm/lib/libcloudhsm_pkcs11.so
      slot: 0
      pin_env: HSM_PIN
      key_alias: onde-prod-witness-key
```

### 4. Launch under your orchestrator

The Witness container needs:

- The CloudHSM client daemon running on the host (or sidecar) so the PKCS#11 library
  can find the cluster.
- The `HSM_PIN` env var populated from Secrets Manager.
- IP-level access to the cluster's ENIs.
- The `/opt/cloudhsm/lib` library directory mounted into the container if the daemon
  runs on the host.

### 5. Operational notes

- **Latency.** CloudHSM PKCS#11 sign operations are typically 5–15 ms per call. Witness
  produces one signature per `.owp` file (not per event), so the latency budget is
  comfortable. If you ever wire HSM signing into a per-event hot path, profile it.
- **Failover.** The CloudHSM client handles intra-cluster HSM failover automatically.
  Multi-region failover requires either a passive standby cluster or a
  per-region key with separate fingerprints and a parent-chain rotation event.
- **Backup / disaster recovery.** Follow the AWS CloudHSM `cloudhsm_mgmt_util backup`
  procedures. The Witness signing key is opaque to AWS — only AWS-managed encrypted
  backups exist; the plaintext key never leaves the FIPS 140-2 Level 3 boundary.

---

## Other validated cloud HSMs

The same shape works for these vendors with only the `library` path changing:

- **Google Cloud HSM** — install the GCP PKCS#11 plugin per Google's docs; library
  path is the plugin's `.so` location. PIN format is the GCP service account JSON
  (sourced via the `pin_env` env var as a single-line JSON).
- **Azure Dedicated HSM** — install the Azure Dedicated HSM client per Microsoft's
  docs; library path is the vendor library shipped by the installer.

On-premises HSMs (Thales / Entrust nShield, Utimaco, Yubico HSM, Marvell LiquidSecurity)
work via their vendor PKCS#11 libraries but are not validated in v0.1.0 testing.

---

## Troubleshooting

**`PKCS#11 library not found or not a regular file`** — the path in `signing.pkcs11.library`
either doesn't exist or isn't readable by the Witness UID. Run `ls -l` on the path as the
Witness user.

**`PKCS#11 token slot N does not contain alias 'X'`** — check that the alias was created
on the same slot you're configured to use. Run `onde key info --pkcs11 --library=...
--slot=N --alias=X` to confirm.

**`identity.signing.pkcs11.pin_env=HSM_PIN is unset or empty`** — the env var is missing
from the Witness process environment. In Kubernetes, double-check the Pod's `env` /
`envFrom` block; in systemd, double-check the unit's `EnvironmentFile`.

**Sign operation is slow** — most cloud HSMs surface a 5–50 ms per-sign latency depending
on region and cluster size. Witness signs once per `.owp` rotation, not once per event,
so the latency is amortised over the whole segment.

**`Failed to install SunPKCS11 provider for library ...`** — the JCA `SunPKCS11` provider
could not load the vendor library. Most often this is a transitive native-deps problem
(missing `libcrypto.so`, wrong arch). Run `ldd <library>` to inspect.
