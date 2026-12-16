# StonePlus

![License](https://img.shields.io/badge/license-Apache%202.0-blue) &nbsp; ![Java](https://img.shields.io/badge/java-21-orange) &nbsp; ![Spring Boot](https://img.shields.io/badge/spring--boot-3.5.0-green) &nbsp; ![Vue](https://img.shields.io/badge/vue-3.5-42b883) &nbsp; ![Tests](https://img.shields.io/badge/tests-1256%20passing-brightgreen)

> **Keep every process on every Linux box under control over SSH — with nothing installed on them.**
> One click to probe, start, stop, release and roll back.

[中文](./README.md) | English

---

## This is probably how you manage processes today

- A process dies, so you SSH into each box, `ps` for the PID, `kill` it, restart it
- A release means `scp`-ing a jar, swapping the file by hand, and hoping it comes up
- You want to know whether the fleet is alive, so you check it machine by machine
- You want to know who touched that server yesterday, so you scroll the chat log

## It takes those jobs off your hands

**You never track a PID.** You describe what the process looks like — command-line features plus
its working directory — and the platform finds it on the remote host. Restart it, reboot the box,
replace the jar: it still recognises the process.

<div align="center">
<img src="./docs/assets/process-matching.en.svg" alt="StonePlus process management: it recognises the process, not the PID" width="800">
</div>

**Nothing gets installed on the managed hosts.** If you can SSH into it, you're done — no agent,
no daemon, no config written to the target machine. Port 22 is the only thing you need open.

**It is production-proven.** The feature set and data model are carried over from an operations
platform that has run in a real production environment.

## How it finds your processes

Today you probably locate a process with `ps -ef | grep order-service | grep -v grep`, then `kill`
whatever PID comes out. It does the same thing — it just moves that command line into the browser:
**you describe the process by its features, and the platform runs ps+grep on the remote host and
adopts the processes it finds.**

| Feature | What you fill in | What you would have typed |
|---|---|---|
| Command-line features (required, repeatable) | Fragments that must **all** appear in the command line | `ps -ef \| grep fragmentA \| grep fragmentB` |
| Exclusions (optional, repeatable) | Fragments that mean "this is not the one" | `\| grep -v fragment` |
| Working directory (optional) | A path prefix of the process working directory | The extra `ls -l /proc/<pid>/cwd` step you do by hand |

Typical cases:

- Running `java -jar /opt/app/order-service.jar` → use `/opt/app/order-service.jar` as the command-line feature
- The same jar runs twice (port 8080 and 8081) → use `order-service.jar` as the feature and set the working directory to `/opt/app/order8081`, so each instance is managed on its own
- You never type `grep -v grep`: the platform greps in a self-match-proof way, so its own probe process never shows up in the results

<div align="center">
<img src="./docs/assets/process-feature-matching.en.svg" alt="StonePlus process feature matching: your ps | grep becomes three lines of features" width="800">
</div>

A bit further:

- **Try the match before you save**: run it once and see how many candidates hit. If there is exactly one, bind it in one click; if not, you get the candidate list (PID / user / working directory / full command line / listening ports) and pick the right one.
- **You stop caring about PIDs once it is bound**: binding records the process user, working directory, start time and full command line as its identity. If the process dies it is flagged automatically; if it restarts with a new PID, it is re-bound through the same features.
- **Matching is literal substring matching, not a regex**: the `.` in `myapp.jar` is a plain character (the platform escapes it for you), so you never accidentally pull in unrelated processes.

## Screenshots

<div align="center">
<img src="./docs/assets/workbench-tm.png" alt="StonePlus workbench" width="800">
</div>
<p align="center"><b>Workbench</b> — an overview of every managed resource.</p>


<div align="center">
<img src="./docs/assets/process-list-tm.png" alt="StonePlus generic service list" width="800">
</div>
<p align="center"><b>Generic services</b> — every managed service on one screen: status, health probes and start/stop right in the table.</p>


<div align="center">
<img src="./docs/assets/process-detail-tm.png" alt="StonePlus generic service detail" width="800">
</div>
<p align="center"><b>Service detail</b> — what a service matches, where it runs and its current state, all on one page.</p>


<div align="center">
<img src="./docs/assets/process-identity-tm.png" alt="StonePlus process identity" width="800">
</div>
<p align="center"><b>Process identity card</b> — the evidence behind "recognise the process, not the PID": process user, working directory, start time and full command line. Expand below for the collected process / host profile and environment variables.</p>

<details><summary>Expand: process extended info</summary>

<div align="center">
<img src="./docs/assets/process-extra-info-tm.png" alt="StonePlus process extended info" width="800">
</div>
<p align="center"><b>Extended info card: process / host profile and environment variables</b></p>

</details>


<div align="center">
<img src="./docs/assets/feature-matching-test-tm.png" alt="StonePlus live match hitting the single process" width="800">
</div>
<p align="center"><b>Feature matching</b> — fill in features, try a live match and recognise the process rather than its PID; when candidates aren't unique, pick the right one from the list.</p>


<div align="center">
<img src="./docs/assets/systemd-list-tm.png" alt="StonePlus systemd services" width="800">
</div>
<p align="center"><b>systemd services</b> — adopt existing systemd units: start, stop, check status and schedule restarts, the same way as generic services.</p>


<div align="center">
<img src="./docs/assets/topology-service-view-tm.png" alt="StonePlus service ledger — service-set view" width="800">
</div>
<p align="center"><b>Service-set view (default entry)</b> — a cluster × service-set matrix: see at a glance which clusters run which services. Expand below for the cluster view and release-unit drill-down.</p>

<details><summary>Expand: cluster view and release unit</summary>

<div align="center">
<img src="./docs/assets/topology-cluster-view-tm.png" alt="StonePlus service ledger — cluster view" width="800">
</div>
<p align="center"><b>Cluster view</b></p>

<div align="center">
<img src="./docs/assets/topology-cell-tm.png" alt="StonePlus service ledger — release unit" width="800">
</div>
<p align="center"><b>Release-unit drill-down</b></p>

</details>


<div align="center">
<img src="./docs/assets/release-list-tm.png" alt="StonePlus release list" width="800">
</div>
<p align="center"><b>Release list</b> — a four-step wizard: pick the artifact, set the scope, map and dry-run, then freeze and execute per release unit. Expand below for the release detail (per-batch progress and row status).</p>

<details><summary>Expand: release detail</summary>

<div align="center">
<img src="./docs/assets/release-detail-tm.png" alt="StonePlus release detail" width="800">
</div>
<p align="center"><b>Release detail</b></p>

</details>


<div align="center">
<img src="./docs/assets/restart-list-tm.png" alt="StonePlus service restart" width="800">
</div>
<p align="center"><b>Restart view</b> — restart a whole service set rolling: set the scope, then freeze and execute per release unit.</p>

## And it handles these on the way

| What it does for you | In practice |
|---|---|
| Start and stop | One click in the browser instead of an SSH session |
| Batch operations | Pick N processes and act on them at once |
| File distribution | Fill in hosts and paths in an Excel sheet, one click, MD5-verified with automatic backup |
| Release and rollback | Upload the artifact, pick the scope, roll it out — and roll it back in one click if it goes wrong |
| Service ledger | A cluster × service matrix: which box runs what, at a glance |
| systemd management | Adopt existing systemd services: start, stop, status, scheduled restarts |
| Browser terminal | SSH straight from the page, with command audit and redaction of sensitive output |
| Account governance | Password expiry reminders, extension, bulk password changes |
| Access control and audit | 12 roles × 43 permission points, and a trail of who did what |

## Portainer / Supervisor / pm2 — how to choose

| | StonePlus | Portainer CE | Supervisor | pm2 |
|---|---|---|---|---|
| What it manages | Any binary process | Docker containers | Its own registered children | Node.js processes |
| Cross-host | ✅ Native | ❌ CE is local-only | ❌ Local | ❌ Local |
| How it connects | ✅ Pure SSH, zero agent | Needs Docker + agent container | Needs supervisord | Needs the pm2 daemon |
| Web UI | ✅ Included | ✅ Included | Third-party | Third-party |
| Access control | ✅ 12 roles × 43 permission points | Coarse; teams are a Business feature | None | None |
| File distribution | ✅ | ❌ | ❌ | ❌ |
| Release and rollback | ✅ | ❌ | ❌ | ❌ |

- Everything is already containerised → **Portainer CE**
- A handful of background scripts on one box → **Supervisor**
- The stack is nothing but Node.js → **pm2**
- Existing servers, not containerised, mixed stacks → **StonePlus**

In one line: StonePlus is not meant to replace Portainer. It is meant to replace the
`ssh + scp` routine.

## Getting it running

You need JDK 21, Maven 3.9+ and MySQL ≥ 5.7.8 (8.0 recommended). Make sure `mvn` is on your PATH and `JAVA_HOME` points at a JDK 21 — neither the build nor the test script guesses paths for you, so a misconfigured setup fails with Maven's own error.

```bash
# Full build with the web console (needs Node ≥ 20 and pnpm)
mvn clean package -DskipTests

# Or backend only — builds without Node / pnpm
mvn clean package -DskipTests -Pskip-frontend

# Create an empty database (schema migrates automatically), export, then start
export STONE_PLUS_DB_URL="jdbc:mysql://127.0.0.1:3306/stone_plus?useSSL=false&allowPublicKeyRetrieval=true"
export STONE_PLUS_DB_USER="your_user"
export STONE_PLUS_DB_PASSWORD="your_password"
export STONE_PLUS_AES_KEY="<the key you generated and stored below>"
java -jar target/stone-plus.jar --spring.profiles.active=prod
```

**Generate the AES key once, then keep using that same key.** Generate it on the first deployment and
immediately copy it into your password manager or config centre:

```bash
openssl rand -hex 16     # 32 hex chars — treat it as a password, do not regenerate it on every restart
```

### Running the tests

The tests need a MySQL instance. Copy the template and fill in your own connection details
(the filled-in file is not committed):

```bash
cp env/test.env.example env/test.local.env
$EDITOR env/test.local.env
```

Then run them through `scripts/mvn-test.sh`, which reads `env/test.local.env` and exports the
variables to the test process:

```bash
scripts/mvn-test.sh test        # unit tests
scripts/mvn-test.sh verify      # unit tests + integration tests (needs MySQL)
```

Exporting the variables by hand works just as well:

```bash
set -a; source env/test.local.env; set +a
mvn test
```

Open `http://127.0.0.1:8080` and log in as the super admin:

- **The first startup creates the super admin `admin` automatically**; its random password is written to
  `logs/.admin-password` (generated once — change it right after the first login).
- As the super admin, go to *User Management* and approve registrations. You **must pick roles** while
  approving (no role = an account with zero permissions; `ADMIN` cannot be granted this way).
- A newly registered user starts as *pending approval*: they can log in but have no permissions until an
  admin approves them to `ACTIVE` and grants roles.

> `STONE_PLUS_AES_KEY` encrypts the stored host passwords and **must never change once data has been
> encrypted**: a new key invalidates every stored password ciphertext at once (they can no longer be
> decrypted and would have to be re-collected); losing the key means the existing passwords are gone
> forever; leaking it means leaking every host password. So keep one backup in a password manager,
> or keep it in exactly one place — an untracked config file such as `conf/prod.env`.
> Without it the backend **refuses to start** (rather than failing on the first stored
> password); the log states the reason and the command to generate one.

## Tech stack

Spring Boot 3.5 + JDK 21 backend, Vue 3.5 + Element Plus frontend, MySQL ≥ 5.7.8 storage, jCasbin for
authorization, Apache MINA SSHD + JSch over SSH, Quartz for scheduling. 1256 back-end unit-test cases (plus 80 integration-test classes that need `mvn verify` with MySQL), 80 front-end unit-test files (plus 4 Playwright end-to-end spec files).

## Documentation

- [`code-index/`](./code-index/README.md) — Chinese code index, layered by module (backend / frontend / crosscutting)
- [`AGENTS.md`](./AGENTS.md) — build and run conventions
- [`demo/fatjar/`](./demo/fatjar/), [`demo/libcp/`](./demo/libcp/) — minimal target services for trying out releases, rollbacks and restarts
- [`CONTRIBUTING.md`](./CONTRIBUTING.en.md) — start here if you want to change the code
- [`SECURITY.md`](./SECURITY.en.md) — report vulnerabilities privately instead of opening a public issue
- [Releases](https://github.com/AlabLan/StonePlus/releases) — version change log

## License

[Apache License 2.0](./LICENSE)

If it saves you time, a ⭐ Star, an Issue or a PR is all welcome.
