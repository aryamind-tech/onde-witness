# Kubernetes Integration Test Plan — Rancher Desktop

A customer-facing, reproducible Kubernetes integration test for Onde Witness. Designed to
run on **Rancher Desktop** on an engineer's laptop in under 90 minutes (including
environment setup) and is portable to any Kubernetes cluster (EKS, AKS, GKE, OpenShift).

The test plan exercises the full Producer → Kafka → Witness → `.owp` file → Verify chain
in a realistic topology, validating four scenarios: happy path, tamper detection, restart
resilience, and license validation.

## Audience

Customer ops engineers running their first Onde Witness deployment, typically during a
pilot kickoff. Familiarity with `kubectl` assumed; deep Kubernetes expertise not required.

## Topology

```
[Test Producer Job] ──► [Kafka StatefulSet] ──► [Onde Witness Deployment]
                                                          │
                                                          ▼
                                          [PersistentVolume: .owp output]
                                                          │
                                                          ▼
                                          [Verify Job (one-shot)]
```

| Component        | What                                                                    |
|------------------|-------------------------------------------------------------------------|
| Kafka            | Bitnami Helm chart (developer-friendly; not for production)             |
| Test Producer    | Custom Job emitting 1000 deterministic events to topic `test-topic`     |
| Onde Witness     | Per-pilot image (see [Image delivery](#2-image-delivery))               |
| PersistentVolume | 5 GiB PVC for `.owp` output                                             |
| Verify Job       | One-shot Job mounting the same PVC and running `onde-verify` CLI        |

The whole topology fits on a laptop with 8 GiB RAM allocated to Rancher Desktop.

## Scope

| In scope                                                            | Out of scope                                                                       |
|---------------------------------------------------------------------|------------------------------------------------------------------------------------|
| 4 end-to-end scenarios on local Rancher Desktop                     | Production-grade Kubernetes deployment (see `docs/deployment.md`, post-08.02)      |
| Customer-perceived deployment experience                            | Multi-region, multi-cluster                                                        |
| Producer → Witness → Verify integration validation                  | Performance benchmarking (separate plan, prompt 10.03)                             |
| Image delivery via Channel A (registry) or Channel B (signed tar)   | Witness against managed Kafka (Confluent Cloud, MSK, Event Hubs)                   |

## Estimated time

| Phase                          | Time   |
|--------------------------------|--------|
| Environment setup (first time) | 30 min |
| Apply manifests                | 5 min  |
| Scenario A (happy path)        | 10 min |
| Scenario B (tampering)         | 5 min  |
| Scenario C (restart)           | 10 min |
| Scenario D (license)           | 5 min  |
| Cleanup                        | 5 min  |
| **Total first run**            | **~70 min** |

---

## 1. Environment setup

### Install Rancher Desktop

Follow [the official Rancher Desktop install guide](https://docs.rancherdesktop.io/getting-started/installation/)
for your OS.

### Resource allocation

Open **Rancher Desktop → Preferences → Virtual Machine** and set:

- **CPUs**: 4 minimum
- **Memory**: 8 GiB minimum (10 GiB recommended)
- **Disk size**: 50 GiB

### Enable Kubernetes

Either backend works (k3s or dockerd). The k3s backend is the default. Confirm Kubernetes
is up:

```bash
kubectl cluster-info
# Kubernetes control plane is running at https://127.0.0.1:6443
```

If `kubectl` is not on your `$PATH`, add `~/.rd/bin` (Rancher Desktop's bin directory) to
your shell profile.

### Install Helm

Required for the Kafka deployment.

```bash
# macOS
brew install helm
# Linux
curl https://raw.githubusercontent.com/helm/helm/main/scripts/get-helm-3 | bash
```

### Confirm a default StorageClass

The Witness output PVC (`manifests/20-pv.yaml`) uses the cluster's default StorageClass.
Rancher Desktop ships `local-path` by default — confirm:

```bash
kubectl get storageclass
# NAME                   PROVISIONER             RECLAIMPOLICY   ...
# local-path (default)   rancher.io/local-path   Delete          ...
```

---

## 2. Image delivery

Per [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md),
Onde Witness is **not** distributed on Docker Hub or any public registry. Every customer
receives the image via one of two channels documented in
[`docs/customer-onboarding/image-access.md`](../../customer-onboarding/image-access.md).
This test plan supports both.

### Channel A — private container registry

```bash
docker login ghcr.io                                         # use the per-customer PAT
docker pull ghcr.io/aryamind-private/onde-witness:0.1.0-kafka
docker tag  ghcr.io/aryamind-private/onde-witness:0.1.0-kafka \
            aryamind/onde-witness:0.1.0-kafka
```

The local re-tag to `aryamind/onde-witness:0.1.0-kafka` matches the image reference in
`manifests/32-witness-deployment.yaml`.

### Channel B — signed tar archive

```bash
# Verify GPG signature first — the Aryamind release public key is published at
# https://onde.io/keys/release.gpg and bundled in the Channel B delivery.
gpg --verify onde-witness-0.1.0-kafka.tar.asc onde-witness-0.1.0-kafka.tar

# Load into Docker
docker load -i onde-witness-0.1.0-kafka.tar
```

**For Rancher Desktop with the containerd (k3s) backend**, an additional step is needed:

```bash
nerdctl --namespace k8s.io load -i onde-witness-0.1.0-kafka.tar
```

This makes the image visible to k3s; without it, pod scheduling fails with
`ErrImagePull`.

### Verify the image is loaded

```bash
docker images | grep onde-witness
# aryamind/onde-witness   0.1.0-kafka   ...
```

### Verify image

The verify Job uses the open-source `aryamind/onde-verify:0.1.0` image, published publicly
to GHCR. Rancher Desktop pulls it automatically — no auth needed.

---

## 3. License key

Apply the per-pilot license JWT before deploying Witness. Two ways:

1. **Edit `manifests/31-witness-license-secret.yaml`** in place, replace the placeholder
   `license:` value with the JWT you received in onboarding Step 3, then apply with the
   rest of the manifest set in section 4.
2. **Create the Secret imperatively** (avoids placing the JWT in YAML on disk):

   ```bash
   kubectl -n onde-test create secret generic witness-license \
     --from-literal=license="$(cat ./pilot-license.jwt)"
   ```

If you skip this step the Witness pod fails to start with a clear `License key is
malformed` or `License key expired at <instant>` message — see Scenario D below for the
fail-fast paths.

---

## 4. Apply manifests

The manifest set is in `manifests/` next to this README. Apply them in order:

```bash
# 1. Namespace
kubectl apply -f manifests/00-namespace.yaml

# 2. Kafka (Bitnami chart, single broker, KRaft mode)
helm upgrade --install kafka oci://registry-1.docker.io/bitnamicharts/kafka \
  --namespace onde-test \
  --version 26.5.0 \
  --values manifests/10-kafka-values.yaml \
  --wait --timeout 5m

# 3. PVC + Witness ConfigMap (config.yaml + demo signing key)
kubectl apply -f manifests/20-pv.yaml
kubectl apply -f manifests/30-witness-config.yaml

# 4. License Secret (edit the placeholder first, see section 3)
kubectl apply -f manifests/31-witness-license-secret.yaml

# 5. Witness Deployment + Service
kubectl apply -f manifests/32-witness-deployment.yaml
```

Wait for the Witness pod to become Ready:

```bash
kubectl -n onde-test rollout status deploy/onde-witness --timeout=180s
```

Confirm Witness logs the License-verified line:

```bash
kubectl -n onde-test logs deploy/onde-witness | grep "License verified"
# License verified: customer=pilot-acme, tier=starter, expires_at=2026-12-31T23:59:59Z
```

If anything stays Pending, see [Troubleshooting](#7-troubleshooting) below.

### Manifest set

The eight manifest files this test plan ships with:

| File                                | Purpose                                                          |
|-------------------------------------|------------------------------------------------------------------|
| `00-namespace.yaml`                 | Dedicated `onde-test` namespace.                                 |
| `10-kafka-values.yaml`              | Bitnami Kafka chart values (single broker, KRaft, no persistence). |
| `20-pv.yaml`                        | 5 GiB PVC for Witness `.owp` output.                             |
| `30-witness-config.yaml`            | ConfigMap with `config.yaml` + demo signing key.                 |
| `31-witness-license-secret.yaml`    | Secret with the pilot license JWT (placeholder).                 |
| `32-witness-deployment.yaml`        | Witness Deployment + ClusterIP Service.                          |
| `40-producer-job.yaml`              | Burst-mode producer (1000 events, ~1 second wall clock).         |
| `40-producer-slow-job.yaml`         | Slow producer (1 event / 50 ms) for Scenario C.                  |
| `50-verify-job.yaml`                | One-shot verify Job, mounts the PVC read-only.                   |

---

## 5. Test scenarios

### Scenario A — Happy path

1. Apply the producer Job:
   ```bash
   kubectl apply -f manifests/40-producer-job.yaml
   ```
2. Wait for the producer to finish (it emits 1000 events to `test-topic` and exits):
   ```bash
   kubectl -n onde-test wait --for=condition=Complete job/test-producer --timeout=300s
   ```
3. Wait for Witness to flush all events. The rotation policy in
   `manifests/30-witness-config.yaml` is `interval: PT1M, max_event_count: 100` so 1000
   events split into ~10 `.owp` files within ~1 minute.
   ```bash
   sleep 90
   kubectl -n onde-test exec deploy/onde-witness -- ls -la /var/lib/onde-witness/output
   # Expect ~10 .owp files
   ```
4. Run the verify Job:
   ```bash
   kubectl apply -f manifests/50-verify-job.yaml
   kubectl -n onde-test wait --for=condition=Complete job/onde-verify --timeout=120s
   kubectl -n onde-test logs job/onde-verify
   ```

**Pass criteria:** the verify Job exits with code 0 and the logs report **1000 events
verified across 10 files, 0 failures, all signatures valid**. Compare against
[`expected-output/scenario-a-verify.txt`](expected-output/scenario-a-verify.txt).

### Scenario B — Tampering detection

1. Run Scenario A through completion.
2. Tamper with one byte of one `.owp` file. The offset `seek=200` lands in the payload
   of the first event — chosen so the per-event hash chain fails first, then cascades into
   the segment Merkle root and downstream segment chain links:
   ```bash
   POD=$(kubectl -n onde-test get pod -l app=onde-witness -o name | head -1)
   kubectl -n onde-test exec $POD -- bash -c '
     FILE=$(ls /var/lib/onde-witness/output/*.owp | head -1)
     printf "\x42" | dd of=$FILE bs=1 seek=200 count=1 conv=notrunc
     echo "tampered: $FILE"
   '
   ```
3. Re-run the verify Job. The Job condition becomes `Failed` (not `Complete`) because the
   verifier exits non-zero:
   ```bash
   kubectl -n onde-test delete job/onde-verify
   kubectl apply -f manifests/50-verify-job.yaml
   kubectl -n onde-test wait --for=condition=Failed --timeout=120s job/onde-verify
   kubectl -n onde-test logs job/onde-verify
   ```

**Pass criteria:** the verify Job exits non-zero and the logs identify the **specific
file**, **specific event**, and **specific check that failed**. Forward propagation: the
following segment's `prev_segment_root` link also fails because it chains back to the
(now-mismatched) Merkle root. Sample expected output:
[`expected-output/scenario-b-verify.txt`](expected-output/scenario-b-verify.txt).

### Scenario C — Witness restart resilience

1. From a clean state (`kubectl -n onde-test delete job --all` and rm previous `.owp`
   files), apply the slow producer:
   ```bash
   kubectl apply -f manifests/40-producer-slow-job.yaml
   ```
2. Wait until ~500 events have been emitted (about 25 seconds in):
   ```bash
   sleep 25
   ```
3. Force-restart the Witness pod:
   ```bash
   kubectl -n onde-test rollout restart deploy/onde-witness
   kubectl -n onde-test rollout status deploy/onde-witness --timeout=120s
   ```
4. Wait for the producer to finish (the slow producer takes ~50 seconds total):
   ```bash
   kubectl -n onde-test wait --for=condition=Complete job/test-producer-slow --timeout=180s
   ```
5. Wait a rotation interval to flush the tail of the stream, then run verify:
   ```bash
   sleep 90
   kubectl -n onde-test delete job/onde-verify --ignore-not-found
   kubectl apply -f manifests/50-verify-job.yaml
   kubectl -n onde-test wait --for=condition=Complete job/onde-verify --timeout=120s
   kubectl -n onde-test logs job/onde-verify
   ```

**Pass criteria:** verify reports **1000 events total, no gaps, no duplicates, all
signatures valid**. The restart should be transparent to event integrity. Witness commits
Kafka offsets only after the containing `.owp` file is durably written, so a mid-write
crash replays from the last committed offset.

Sample expected output:
[`expected-output/scenario-c-verify.txt`](expected-output/scenario-c-verify.txt).

### Scenario D — License key validation

1. Apply the placeholder Secret as-shipped — its `license:` value is intentionally invalid:
   ```bash
   kubectl apply -f manifests/31-witness-license-secret.yaml
   kubectl -n onde-test rollout restart deploy/onde-witness
   ```
2. The Witness pod should enter `CrashLoopBackOff`. Read the logs:
   ```bash
   kubectl -n onde-test logs deploy/onde-witness | grep -i license
   # Expected one of:
   #   FATAL: License key is malformed (not a valid signed JWT). Contact support@onde.io ...
   #   FATAL: License key signature did not match the bundled Aryamind ...
   #   FATAL: License key expired at <instant>. Contact support@onde.io to renew.
   ```
3. Apply a valid pilot license JWT and confirm Ready:
   ```bash
   kubectl -n onde-test create secret generic witness-license \
     --from-literal=license="$(cat ./pilot-license.jwt)" \
     --dry-run=client -o yaml | kubectl apply -f -
   kubectl -n onde-test rollout restart deploy/onde-witness
   kubectl -n onde-test rollout status deploy/onde-witness --timeout=120s
   kubectl -n onde-test logs deploy/onde-witness | grep "License verified"
   ```

**Pass criteria:** invalid license blocks startup with a customer-actionable error message
naming `support@onde.io`; valid license logs `License verified: customer=<id>,
tier=<tier>, expires_at=<instant>` and the Deployment becomes Available. Sample expected
output: [`expected-output/scenario-d-witness.txt`](expected-output/scenario-d-witness.txt).

---

## 6. Cleanup

### Full teardown

```bash
helm uninstall kafka --namespace onde-test
kubectl delete namespace onde-test
```

This removes everything including the PVC. Any `.owp` files generated during testing are
gone with the namespace.

### Preserve namespace (between test runs)

To keep the namespace and re-run scenarios from a clean state:

```bash
kubectl -n onde-test delete job --all
kubectl -n onde-test exec deploy/onde-witness -- bash -c 'rm -f /var/lib/onde-witness/output/*.owp'
```

Then re-apply the producer Job and re-run verify.

---

## 7. Troubleshooting

| Symptom                                                          | Likely cause                                       | Resolution |
|------------------------------------------------------------------|----------------------------------------------------|------------|
| `ErrImagePull` on Witness pod                                    | Image not loaded into the k3s containerd namespace | `nerdctl --namespace k8s.io load -i onde-witness-*.tar` |
| Witness pod CrashLoopBackOff with `License key ...`              | License Secret holds placeholder / invalid / expired JWT | See section 3; replace with pilot JWT |
| Witness pod CrashLoopBackOff with `Failed to read Witness config from /etc/onde-witness/config/config.yaml` | ConfigMap mount missing or YAML syntax error | `kubectl -n onde-test get cm onde-witness-config -o yaml` to inspect |
| Producer Job stuck in `ContainerCreating`                        | Kafka broker not yet reachable                     | Wait for the Kafka StatefulSet pod to reach `Ready`; check `kubectl -n onde-test get pods` |
| Verify Job logs show `no .owp files found`                       | Witness hasn't flushed yet                         | Wait for the rotation interval (default 1 minute) and re-run the verify Job |
| Witness container `OOMKilled`                                    | 8 GiB RAM allocated to Rancher Desktop is tight    | Raise to 10 GiB; or shrink Kafka's heap via Bitnami chart `heapOpts` |
| Tamper scenario reports the wrong event                          | Tamper offset (`seek=200`) is in the file header, not the payload | Adjust the offset; the test plan picks a known-payload byte for clearer attribution |
| Scenario C produces fewer than 1000 events                       | Rotation interval did not flush the tail of the stream | After producer completes, `sleep 90` then re-run verify |

---

## 8. Sample expected output

The `expected-output/` directory contains the verify Job's stdout (and Witness logs for
Scenario D) for each scenario, captured from a green run. Customers compare their run
output against these files to confirm correctness without needing to interpret
cryptographic detail themselves.

| Scenario                                | Fixture                                                                   |
|-----------------------------------------|---------------------------------------------------------------------------|
| A — Happy path verify output            | [`expected-output/scenario-a-verify.txt`](expected-output/scenario-a-verify.txt)   |
| B — Tampering attribution verify output | [`expected-output/scenario-b-verify.txt`](expected-output/scenario-b-verify.txt)   |
| C — Restart-resilience verify output    | [`expected-output/scenario-c-verify.txt`](expected-output/scenario-c-verify.txt)   |
| D — License validation Witness logs     | [`expected-output/scenario-d-witness.txt`](expected-output/scenario-d-witness.txt) |

The fixtures are **synthetic but realistic** — produced from a representative run of the
test plan with timestamps and Witness instance IDs that match the manifests in this
directory. Your run's timestamps and the exact event-offset attribution byte will differ;
the **structure** (counts, pass/fail markers, the form of the tamper-attribution block)
is what to compare.

---

## 9. Internal regression CI

A nightly CI job in this repo runs scenarios A-D against a
[kind](https://kind.sigs.k8s.io/) cluster (kind, not Rancher Desktop, because Rancher
Desktop is desktop software not designed for CI). Failures fail the build and block
release.

- Workflow: [`.github/workflows/k8s-integration.yml`](../../../.github/workflows/k8s-integration.yml)
- Schedule: nightly at 03:00 UTC, manual `workflow_dispatch` on demand.
- Image source: the same image tarball produced by `build-witness.yml`, downloaded as a
  workflow artifact (no long-lived registry PAT in CI).
- License key: bound to the `WITNESS_LICENSE_JWT_CI` repository secret. Listed in
  [`EXECUTION_NOTES.md`](../../../EXECUTION_NOTES.md) under the 10.06 operator manual
  actions block. Until the secret is bound, the workflow YAML is in place but the
  `secrets.WITNESS_LICENSE_JWT_CI` expression resolves to an empty string and Scenario D's
  positive-path step fails — that is the desired forcing function for the operator to
  generate a CI-only test license against the production issuer.

### Operator actions required before first CI run

1. Generate a long-lived (12-month) "CI test pilot" license JWT against the Aryamind
   license-issuance private key, using the off-image issuer tool from
   `docs/customer-onboarding/image-access.md` Step 3.
2. Bind it as the `WITNESS_LICENSE_JWT_CI` repository secret in GitHub Settings → Secrets
   and Variables → Actions.
3. Bind `LATEST_BUILD_RUN_ID` to the most recent green `build-witness.yml` run ID. The CI
   workflow uses it to fetch the witness image tarball artifact via the GitHub Artifacts
   API. Refresh on every successful production build (mechanise this with a separate
   workflow when the cadence justifies it; manual for v0.1.0).

---

## See also

- [`onde-witness/docs/configuration.md`](../../configuration.md) — full Witness YAML config reference
- [`onde-witness/docs/deployment.md`](../../deployment.md) (post-08.02) — production
  Kubernetes deployment, distinct from this test-plan target
- [`onde-witness/docs/customer-onboarding/image-access.md`](../../customer-onboarding/image-access.md) —
  six-step image + license delivery procedure (Channels A and B)
- [`onde-witness/examples/sales-demo/`](../../../examples/sales-demo/) — Docker
  Compose-based 60-second demo for evaluators who want a quick try without Kubernetes
- [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md) —
  Onde licensing & distribution strategy (no public Docker Hub; private direct delivery)
