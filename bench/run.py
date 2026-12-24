"""Measures RTPie on a fresh Paper server.

    ./gradlew build :bench:jar
    python bench/run.py --server paper.jar --papi PlaceholderAPI.jar

Every round starts with a new world made from the same seed. By starting the server you agree to the Minecraft EULA
(https://aka.ms/MinecraftEULA).
"""
import argparse
import contextlib
import json
import pathlib
import shutil
import statistics
import subprocess

HERE = pathlib.Path(__file__).resolve().parent
PROPERTIES = """level-seed=rtpie
online-mode=false
server-port=25590
view-distance=4
simulation-distance=4
spawn-protection=0
"""
# no ready spots, so nothing runs next to what is measured
CONFIG = """ready-spots: 0
avoid-claims: false
defaults:
  radius: { min: 100, max: 10000 }
worlds:
  world_nether:
    radius: { min: 50, max: 5000 }
"""


def run(args, folder):
    shutil.rmtree(folder, ignore_errors=True)
    plugins = folder / "plugins"
    (plugins / "RTPie").mkdir(parents=True)
    (plugins / "RTPie/config.yml").write_text(CONFIG)
    jar = args.jar or max((HERE.parent / "build/libs").glob("RTPie-*.jar"), key=lambda file: file.stat().st_mtime)
    shutil.copy(jar, plugins / "RTPie.jar")
    shutil.copy(HERE / "build/libs/RTPieBench.jar", plugins)
    shutil.copy(args.papi, plugins / "PlaceholderAPI.jar")
    (folder / "eula.txt").write_text("eula=true\n")
    (folder / "server.properties").write_text(PROPERTIES)
    for shared in ("libraries", "versions", "cache"):  # what Paper unpacks on its first start
        if (args.work / shared).is_dir():
            shutil.copytree(args.work / shared, folder / shared)
    with open(folder / "console.txt", "wb") as log, contextlib.suppress(subprocess.TimeoutExpired):
        subprocess.run([args.java, f"-Xms{args.heap}", f"-Xmx{args.heap}", "-jar", str(args.server.resolve()), "--nogui"],
                       cwd=folder, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=240)
    for shared in ("libraries", "versions", "cache"):
        if not (args.work / shared).is_dir() and (folder / shared).is_dir():
            shutil.copytree(folder / shared, args.work / shared)
    results = folder / "bench-results.json"
    if not results.is_file():
        raise SystemExit(f"the benchmark did not finish, see {folder / 'console.txt'}")
    return json.loads(results.read_text())


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--server", type=pathlib.Path, required=True)
    parser.add_argument("--papi", type=pathlib.Path, required=True)
    parser.add_argument("--jar", type=pathlib.Path, help="default: the newest in build/libs")
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--heap", default="1536M")
    parser.add_argument("--java", default="java")
    parser.add_argument("--work", type=pathlib.Path, default=HERE / "build/run")
    parser.add_argument("--out", type=pathlib.Path)
    args = parser.parse_args()
    args.work = args.work.resolve()
    args.work.mkdir(parents=True, exist_ok=True)

    rounds = []
    for number in range(args.rounds):
        print(f"round {number + 1} of {args.rounds}", flush=True)
        rounds.append(run(args, args.work / "server"))
    if args.out:
        args.out.write_text(json.dumps(rounds, indent=1) + "\n")

    for index, workload in enumerate(rounds[0]["results"]):
        print(f"\n{workload['name']:28}{'median':>14}{'lowest':>14}{'highest':>14}")
        for metric in workload:
            if metric != "name":
                values = [r["results"][index][metric] for r in rounds]
                print(f"  {metric:26}{statistics.median(values):14g}{min(values):14g}{max(values):14g}")


if __name__ == "__main__":
    main()
