import argparse
import sys
from pathlib import Path

from .executor import OUTPUT_LIMIT, failure, initialize, invoke, json_bytes
from .validator import CONFIG_LIMIT, strict_json, verify


def main():
    parser = argparse.ArgumentParser(description="StudyPilot Plugin Bundle v1 runtime")
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("verify", "init", "invoke"):
        command = commands.add_parser(name)
        command.add_argument("--bundle-dir", required=True, type=Path)
        if name == "verify":
            command.add_argument("--smoke", action="store_true",
                                 help="Run the first GET route with a disposable database")
    args = parser.parse_args()

    if args.command == "verify":
        result = verify(args.bundle_dir, smoke=args.smoke)
        exit_code = 0 if result["ok"] else 1
    elif args.command == "init":
        result = initialize(args.bundle_dir)
        exit_code = 0 if result["status"] == 200 else 1
    else:
        data = sys.stdin.buffer.read(CONFIG_LIMIT + 1)
        exit_code = 0
        if len(data) > CONFIG_LIMIT:
            result = failure(413, "Plugin request exceeds 512 KiB")
            exit_code = 1
        else:
            try:
                request = strict_json(data)
            except (ValueError, RecursionError):
                result = failure(400, "Invalid request JSON")
                exit_code = 1
            else:
                result = invoke(args.bundle_dir, request)
    output = json_bytes(result) + b"\n"
    if args.command == "verify" and len(output) > OUTPUT_LIMIT:
        output = json_bytes({
            "ok": False, "errors": ["Verification output exceeds 512 KiB"],
            "warnings": [], "manifest": None, "smoke": result["smoke"],
            "diagnostics": [{
                "code": "verify.output_limit", "file": "manifest.json", "line": None,
                "message": "Verification output exceeds 512 KiB",
                "hint": "Keep manifest metadata and agent tool input schemas concise.",
            }],
        }) + b"\n"
        exit_code = 1
    sys.stdout.buffer.write(output)
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
