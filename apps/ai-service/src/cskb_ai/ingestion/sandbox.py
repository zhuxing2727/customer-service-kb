"""One document per process; no network, bounded address space and execution time."""

import asyncio
import base64
import json
import os
import socket
import subprocess
import sys
from pathlib import Path

from cskb_ai.core.errors import ServiceError


def limits():
    if os.name == "nt":
        import ctypes
        from ctypes import wintypes
        class Basic(ctypes.Structure):
            _fields_ = [("process_time", ctypes.c_int64), ("job_time", ctypes.c_int64),
                        ("flags", wintypes.DWORD), ("minimum", ctypes.c_size_t),
                        ("maximum", ctypes.c_size_t), ("active", wintypes.DWORD),
                        ("affinity", ctypes.c_size_t), ("priority", wintypes.DWORD),
                        ("scheduling", wintypes.DWORD)]
        class IO(ctypes.Structure):
            _fields_ = [(n, ctypes.c_uint64) for n in ("read_ops", "write_ops", "other_ops", "read", "write", "other")]
        class Extended(ctypes.Structure):
            _fields_ = [("basic", Basic), ("io", IO), ("process_memory", ctypes.c_size_t),
                        ("job_memory", ctypes.c_size_t), ("peak_process", ctypes.c_size_t), ("peak_job", ctypes.c_size_t)]
        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel.CreateJobObjectW.restype = wintypes.HANDLE
        kernel.SetInformationJobObject.argtypes = [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD]
        kernel.AssignProcessToJobObject.argtypes = [wintypes.HANDLE, wintypes.HANDLE]
        kernel.GetCurrentProcess.restype = wintypes.HANDLE
        job = kernel.CreateJobObjectW(None, None)
        info = Extended();info.basic.flags = 0x100 | 0x2000 | 0x8
        info.basic.active = 1;info.process_memory = 512 * 1024 * 1024
        if not job or not kernel.SetInformationJobObject(job, 9, ctypes.byref(info), ctypes.sizeof(info)) or not kernel.AssignProcessToJobObject(job, kernel.GetCurrentProcess()):
            raise ServiceError("PARSER_SANDBOX_UNAVAILABLE")
    else:
        import resource
        resource.setrlimit(resource.RLIMIT_AS, (512 * 1024 * 1024,) * 2)
        resource.setrlimit(resource.RLIMIT_CPU, (60, 60))
        resource.setrlimit(resource.RLIMIT_NOFILE, (32, 32))

    def denied(*args, **kwargs):
        raise PermissionError("PARSER_NETWORK_DISABLED")
    socket.socket = denied
    socket.create_connection = denied
    subprocess.Popen = denied
    os.system = denied


async def parse_isolated(data, media_type=None, file_name="", timeout=60):
    if len(data) > 20 * 1024 * 1024:
        raise ServiceError("SOURCE_SIZE_LIMIT")
    env = {k: v for k, v in os.environ.items() if k in {"SYSTEMROOT", "PATH", "TEMP", "TMP", "PYTHONPATH"}}
    env["PYTHONIOENCODING"] = "utf-8"
    env["PYTHONPATH"] = str(Path(__file__).resolve().parents[2])
    process = await asyncio.create_subprocess_exec(sys.executable, "-m", "cskb_ai.ingestion.sandbox",
        stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE, env=env)
    try:
        output, _ = await asyncio.wait_for(process.communicate(json.dumps({"data": base64.b64encode(data).decode(),
            "mediaType": media_type, "fileName": file_name}).encode()), timeout)
    except TimeoutError:
        raise ServiceError("PARSER_TIMEOUT") from None
    finally:
        if process.returncode is None:
            process.kill()
            await process.communicate()
    if process.returncode or len(output) > 24 * 1024 * 1024:
        raise ServiceError("PARSER_RESOURCE_LIMIT")
    value = json.loads(output)
    if "error" in value:
        raise ServiceError(value["error"])
    return value


if __name__ == "__main__":
    try:
        limits()
        from cskb_ai.ingestion.parsers import parse_document
        request = json.loads(sys.stdin.buffer.read(29 * 1024 * 1024))
        result = parse_document(base64.b64decode(request["data"], validate=True), request.get("mediaType"), request.get("fileName", ""))
    except ServiceError as exc:
        result = {"error": exc.code}
    except Exception:
        result = {"error": "MALFORMED_DOCUMENT"}
    sys.stdout.write(json.dumps(result, ensure_ascii=True))
