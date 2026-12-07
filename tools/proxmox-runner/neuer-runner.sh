#!/bin/bash
# neuer-runner <Repo> - richtet fuer ein Repo von Eggaossi einen GitHub-Runner im Container gh-runner (LXC 1020) ein
# und stellt den Android-Workflow (.github/workflows/build.yml) auf den Proxmox um.
# Token (fine-grained "Proxmox-Runner": Administration, Contents, Workflows = Read and write) liegt in /root/.gh-token.
# Aufruf im Container als root:  neuer-runner Kik-Player-Android
# Vom Proxmox-Host:              pct exec 1020 -- neuer-runner Kik-Player-Android
# Stand: 07.12.2026, Quelle: Repo Preis-Suche-Android, tools/proxmox-runner/neuer-runner.sh
set -e
OWNER=Eggaossi
R="$1"
[ -z "$R" ] && { echo "Aufruf: neuer-runner <Repo>"; exit 1; }
[ -r /root/.gh-token ] || { echo "FEHLER: /root/.gh-token fehlt"; exit 1; }
GT=$(cat /root/.gh-token)
API=https://api.github.com/repos/$OWNER/$R
H=(-H "Authorization: Bearer $GT" -H "Accept: application/vnd.github+json")
K=$(echo "$R" | tr 'A-Z' 'a-z')
D=/home/runner/$K

echo "== $R =="
INFO=$(curl -sf "${H[@]}" "$API") || { echo "FEHLER: Repo $R nicht gefunden (Name genau so wie auf GitHub?)"; exit 1; }
if [ "$(echo "$INFO" | jq -r .private)" != "true" ]; then
  echo "ABBRUCH: $R ist oeffentlich - dort nie ein eigener Runner (fremder Code koennte am Proxmox laufen)."
  exit 1
fi
NAME=$(echo "$INFO" | jq -r .name)   # richtige Schreibweise
BR=$(echo "$INFO" | jq -r .default_branch)

# 1) Workflow pruefen: nur Android/Gradle-Builds auf Linux
WF=$(curl -sf "${H[@]}" -H "Accept: application/vnd.github.raw" "$API/contents/.github/workflows/build.yml?ref=$BR") || {
  echo "ABBRUCH: keine .github/workflows/build.yml in $NAME"; exit 1; }
if ! echo "$WF" | grep -qE "gradlew|assembleRelease"; then
  echo "ABBRUCH: build.yml baut nicht mit Gradle (kein Android?). Nur Android-Apps kommen auf den Proxmox."
  exit 1
fi

# 2) Runner anmelden (kurzer Anmelde-Token kommt von GitHub)
RT=$(curl -sf -X POST "${H[@]}" "$API/actions/runners/registration-token" | jq -r .token)
[ -z "$RT" ] || [ "$RT" = "null" ] && { echo "FEHLER: kein Anmelde-Token (Recht Administration fehlt?)"; exit 1; }
if [ ! -x "$D/config.sh" ]; then
  V=$(curl -s https://api.github.com/repos/actions/runner/releases/latest | jq -r .tag_name | tr -d v)
  echo "Lade Runner $V ..."
  su - runner -c "mkdir -p $D && cd $D && curl -sSLo r.tgz https://github.com/actions/runner/releases/download/v$V/actions-runner-linux-x64-$V.tar.gz && tar xzf r.tgz && rm r.tgz"
fi
if [ -f "$D/.service" ]; then (cd $D && ./svc.sh stop >/dev/null 2>&1 || true; ./svc.sh uninstall >/dev/null 2>&1 || true); fi
su - runner -c "cd $D && ./config.sh remove --token $RT >/dev/null 2>&1 || true"
su - runner -c "cd $D && ./config.sh --unattended --url https://github.com/$OWNER/$NAME --token $RT --name proxmox-$K --labels proxmox --replace >/dev/null"
grep -q ANDROID_HOME $D/.env 2>/dev/null || \
  printf 'ANDROID_HOME=/opt/android-sdk\nANDROID_SDK_ROOT=/opt/android-sdk\nJAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64\n' >> $D/.env
chown runner:runner $D/.env
(cd $D && ./svc.sh install runner >/dev/null && ./svc.sh start >/dev/null)
echo "Runner proxmox-$K laeuft: $(systemctl is-active actions.runner.$OWNER-$NAME.proxmox-$K.service 2>/dev/null || echo ?)"

# 3) Workflow umstellen (runs-on ubuntu-latest -> [self-hosted, proxmox])
if echo "$WF" | grep -q "runs-on: \[self-hosted, proxmox\]"; then
  echo "Workflow baut schon auf dem Proxmox."
else
  T=$(mktemp -d)
  git clone -q --depth 1 -b "$BR" "https://x-access-token:$GT@github.com/$OWNER/$NAME.git" "$T/r"
  cd "$T/r"
  sed -i 's/^\(\s*\)runs-on: ubuntu-latest/\1# Eigener Runner auf dem Proxmox (LXC 1020 gh-runner)\n\1runs-on: [self-hosted, proxmox]/' .github/workflows/build.yml
  if git diff --quiet; then
    echo "HINWEIS: in build.yml kein 'runs-on: ubuntu-latest' gefunden - bitte Claude fragen."
  else
    git -c user.name="Eggaossi" -c user.email="eggaossi@users.noreply.github.com" commit -qam "Build auf eigenem Runner am Proxmox (gh-runner)"
    git push -q origin "$BR"
    echo "Workflow umgestellt und gepusht - der naechste Build laeuft auf dem Proxmox."
  fi
  cd / && rm -rf "$T"
fi
echo "FERTIG: $NAME"
