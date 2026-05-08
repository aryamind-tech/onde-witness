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
| Kafka            | Bitnami Helm chart (developer-friendly; not for production)            |
| Test Producer    | Custom Job emitting 1000 deterministic events to topic `test-topic`     |
| Onde Witness     | Per-pilot image (see [Image delivery](#3-image-delivery))              |
| PersistentVolume | 5 GiB PVC for `.owp` output                                            |
| Verify Job       | One-shot Job mounting the same PVC and running the open `onde-verify` CLI |

The whole topology fits on a laptop with 8 GiB RAM allocated to Rancher Desktop.

## Scope

| In scope                                                            | Out of scope                                            |
|---------------------------------------------------------------------|---------------------------------------------------------|
| 4 end-to-end scenarios on local Rancher Desktop                     | Production-grade Kubernetes deployment (see [`docs/deployment.md`](../../deployment.md)) |
| Customer-perceived deployment experience                            | Multi-region, multi-cluster                             |
| Producer → Witness → Verify integration validation                  | Performance benchmarking (separate plan)                 |
| Image delivery via Channel A (registry) or Channel B (signed tar)   | Witness against managed Kafka (Confluent Cloud, MSK, Event Hubs) |

## Estimated time

| Phase | Time |
|---|---|
| Environment setup (first time) | 30 min |
| Apply manifests | 5 min |
| Scenario A (happy path) | 10 min |
| Scenario B (tampering) | 5 min |
| Scenario C (restart) | 10 min |
| Scenario D (license) | 5 min |
| Cleanup | 5 min |
| **Total first run** | **~70 min** |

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

---

## 2. Image delivery

> **TBD — provided in pilot delivery package.** Per
> [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md),
> Onde Witness is not on Docker Hub or any public registry. The exact image coordinates
> below are filled in by your pilot delivery — pending finalisation of prompt 07.02
> (Witness private delivery infrastructure).

Two channels supported:

### Channel A — private container registry

```bash
docker pull <your-pilot-registry>/aryamind/onde-witness:0.1.0-kafka
# k3s (Rancher Desktop's default backend) picks this up automatically
# from the Docker daemon's image cache.
```

### Channel B — signed tar archive

```bash
# Verify GPG signature first — the public key is in the
# onde-protocol/docs/release-gpg-key.md customer-facing doc
gpg --verify onde-witness-0.1.0-kafka.tar.gz.asc onde-witness-0.1.0-kafka.tar.gz

# Load into Docker
docker load -i onde-witness-0.1.0-kafka.tar.gz
```

**For Rancher Desktop with the containerd (k3s) backend**, an additional step is needed:

```bash
nerdctl --namespace k8s.io load -i onde-witness-0.1.0-kafka.tar.gz
```

This makes the image visible to k3s; without it, pod scheduling fails with
`ErrImagePull`.

### Verify the image is loaded

```bash
docker images | grep onde-witness
# Should show the image with the expected tag
```

---

## 3. Apply manifests

The manifest set is in `manifests/` next to this README. Apply them in order:

```bash
kubectl apply -f manifests/00-namespace.yaml
helm upgrade --install kafka oci://registry-1.docker.io/bitnamicharts/kafka \
  --namespace onde-test \
  --version 26.5.0 \
  --values manifests/10-kafka-values.yaml
kubectl apply -f manifests/20-pv.yaml
kubectl apply -f manifests/30-witness-config.yaml
kubectl apply -f manifests/31-witness-license-secret.yaml   # see Scenario D
kubectl apply -f manifests/32-witness-deployment.yaml
```

Wait for everything to reach Ready:

```bash
kubectl -n onde-test wait --for=condition=Ready pod --all --timeout=300s
```

If anything stays Pending, see [Troubleshooting](#troubleshooting) below.

---

## 4. Test scenarios

### Scenario A — Happy path

1. Apply the producer Job:
   ```bash
   kubectl apply -f manifests/40-producer-job.yaml
   ```
2. Wait for the producer to finish (it emits 1000 events to `test-topic` and exits):
   ```bash
   kubectl -n onde-test wait --for=condition=Complete job/test-producer --timeout=300s
   ```
3. Wait for Witness to flush all events. The default rotation policy in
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
verified, 0 failures, all signatures valid**. Sample expected output is in
`expected-output/scenario-a.txt`.

### Scenario B — Tampering detection

1. Run Scenario A through completion.
2. Tamper with one byte in one `.owp` file:
   ```bash
   POD=$(kubectl -n onde-test get pod -l app=onde-witness -o name | head -1)
   kubectl -n onde-test exec $POD -- bash -c '
     FILE=$(ls /var/lib/onde-witness/output/*.owp | head -1)
     printf "\x42" | dd of=$FILE bs=1 seek=200 count=1 conv=notrunc
     echo "tampered: $FILE"
   '
   ```
3. Re-run the verify Job:
   ```bash
   kubectl -n onde-test delete job/onde-verify
   kubectl apply -f manifests/50-verify-job.yaml
   kubectl -n onde-test wait --for=condition=Complete --for=condition=Failed job/onde-verify --timeout=60s
   kubectl -n onde-test logs job/onde-verify
   ```

**Pass criteria:** the verify Job exits non-zero and the logs identify the **specific
file**, **specific event** (or the chain-Merkle-mismatch attribution), and **specific
check that failed**. Sample expected output: `expected-output/scenario-b.txt`.

### Scenario C — Witness restart resilience

1. Apply a "slow producer" variant that emits one event every 50 ms (so we have time to
   restart Witness mid-stream):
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
4. Wait for the producer to finish:
   ```bash
   kubectl -n onde-test wait --for=condition=Complete job/test-producer-slow --timeout=180s
   ```
5. Run verify (delete and re-apply):
   ```bash
   kubectl -n onde-test delete job/onde-verify --ignore-not-found
   kubectl apply -f manifests/50-verify-job.yaml
   kubectl -n onde-test wait --for=condition=Complete job/onde-verify --timeout=120s
   kubectl -n onde-test logs job/onde-verify
   ```

**Pass criteria:** verify reports **1000 events total, no gaps, no duplicates, all
signatures valid**. The restart should be transparent to event integrity. Witness commits
Kafka offsets only after the containing `.owp` file is durably written, so a mid-write
crash replays from the last committed offset.

Sample expected output: `expected-output/scenario-c.txt`.

### Scenario D — License key validation

> **Status: TBD — license key infrastructure pending 07.02 (Witness private delivery).**
> The 0.1.0-SNAPSHOT image does not yet enforce license validation at startup; once
> 07.02 wires it, this scenario validates the enforcement.

1. Re-apply the Witness deployment with an invalid license JWT:
   ```bash
   kubectl -n onde-test create secret generic witness-license \
     --from-literal=license=expired.invalid.jwt \
     --dry-run=client -o yaml | kubectl apply -f -
   kubectl -n onde-test rollout restart deploy/onde-witness
   ```
2. Witness pod should fail to start with a clear error in logs:
   ```bash
   kubectl -n onde-test logs deploy/onde-witness | grep -i license
   # Expected: "license validation failed: <reason>"
   ```
3. Replace with a valid license:
   ```bash
   kubectl -n onde-test create secret generic witness-license \
     --from-literal=license=$(cat ./valid-license.jwt) \
     --dry-run=client -o yaml | kubectl apply -f -
   kubectl -n onde-test rollout restart deploy/onde-witness
   kubectl -n onde-test wait --for=condition=Available deploy/onde-witness --timeout=60s
   ```

**Pass criteria:** invalid license blocks startup with a diagnostic log line; valid
license allows startup. Sample expected output: `expected-output/scenario-d.txt`.

---

## 5. Cleanup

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
kubectl -n onde-test exec deploy/onde-witness -- rm -rf /var/lib/onde-witness/output/*
```

Then re-apply the producer Job and re-run verify.

---

## 6. Troubleshooting

| Symptom                                                          | Likely cause                                       | Resolution |
|------------------------------------------------------------------|----------------------------------------------------|------------|
| `ErrImagePull` on Witness pod                                    | Image not loaded into the k3s containerd namespace | `nerdctl --namespace k8s.io load -i onde-witness-*.tar.gz` |
| Witness pod CrashLoopBackOff with `Failed to read Witness config from /etc/onde-witness/config/config.yaml` | ConfigMap mount missing or YAML syntax error | `kubectl -n onde-test get cm onde-witness-config -o yaml` to inspect |
| Producer Job stuck in `ContainerCreating`                        | Kafka broker not yet reachable                     | Wait for the Kafka StatefulSet pods to reach `Ready`; check `kubectl -n onde-test get pods` |
| Verify Job logs show "no .owp files found"                       | Witness hasn't flushed yet                         | Wait for the rotation interval (default 1 minute) and re-run the verify Job |
| Witness container OOMKilled                                      | 8 GiB RAM allocated to Rancher Desktop is tight    | Raise to 10 GiB; or shrink Kafka's heap via Bitnami chart `heapOpts` |
| Tamper scenario reports the wrong event                          | Tamper offset (`seek=200`) is in the file header, not the payload | Adjust the offset; the test plan picks a known-payload byte for clearer attribution |

---

## 7. Sample expected output

The `expected-output/` directory contains the verify Job's stdout for each scenario,
captured from a green run. Customers compare their run output against these files to
confirm correctness without needing to interpret cryptographic detail themselves.

> **TBD:** files in `expected-output/` are stubbed today (scenario-A.txt etc. are empty
> placeholders). Populated during the first end-to-end run by the pilot delivery team.

---

## 8. Internal regression CI

A nightly CI job in the `aryamind-tech/onde-witness` repo runs scenarios A-D against a
[kind](https://kind.sigs.k8s.io/) cluster (kind, not Rancher Desktop, because Rancher
Desktop is desktop software not designed for CI). Failures fail the build and block
release.

> **Status: TBD.** The CI workflow file `.github/workflows/k8s-integration-test.yml` is
> not yet present in the repo — it depends on the private-delivery image-pull credentials
> being configured in CI secrets, which is gated on prompt 07.02. Captured in
> `findings.md` 10.06 entry.

---

## See also

- [`onde-witness/docs/configuration.md`](../../configuration.md) — full Witness YAML config reference
- [`onde-witness/docs/deployment.md`](../../deployment.md) (post-08.02) — production
  Kubernetes deployment, distinct from this test-plan target
- [`onde-witness/examples/sales-demo/`](../../../examples/sales-demo/) — Docker
  Compose-based 60-second demo for evaluators who want a quick try without Kubernetes
- [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md) —
  Onde licensing & distribution strategy (no public Docker Hub; private direct delivery)
