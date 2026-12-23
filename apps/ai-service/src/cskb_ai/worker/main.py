import argparse
import asyncio
import os
import signal
import socket
from cskb_ai.core.settings import Settings
from cskb_ai.runtime import build_runtime
from cskb_ai.worker.rabbit import consume


async def run(settings):
    runtime = build_runtime(settings)
    if runtime is None or runtime.store is None or not settings.rabbitmq_url:
        raise SystemExit("WORKER_DEPENDENCIES_UNCONFIGURED")
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for signum in (signal.SIGTERM, signal.SIGINT):
        try:
            loop.add_signal_handler(signum, stop.set)
        except NotImplementedError:
            signal.signal(signum, lambda *_: loop.call_soon_threadsafe(stop.set))
    from pathlib import Path
    async def heartbeat():
        while True:
            Path("/tmp/worker-heartbeat").touch()
            await asyncio.sleep(10)
    task = asyncio.create_task(heartbeat())
    try:
        await consume(runtime, settings, os.environ.get("WORKER_ID", socket.gethostname()), stop)
    finally:
        task.cancel()
        await asyncio.gather(task, return_exceptions=True)
        Path("/tmp/worker-heartbeat").unlink(missing_ok=True)
        await runtime.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check-config", action="store_true")
    args = parser.parse_args()
    settings = Settings.from_env(os.environ, "worker")
    if args.check_config:
        print(f"WORKER_CONFIG role={settings.role} environment={settings.environment} dependencies_configured={settings.configured}")
        return 0
    asyncio.run(run(settings))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
