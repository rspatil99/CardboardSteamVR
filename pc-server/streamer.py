#!/usr/bin/env python3
"""
CardboardSteamVR PC Streamer
Captures Windows desktop / SteamVR VR View using FFmpeg (NVENC on Azure GPU or libx264 fallback)
and streams length-prefixed H.264 Annex-B frames over TCP port 9944 to the Android app.
"""
import argparse
import socket
import struct
import subprocess
import sys


def get_local_ips():
    ips = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127."):
                ips.append(ip)
    except Exception:
        pass
    return sorted(set(ips))


def iter_h264_frames(pipe):
    """Yield complete H.264 Annex-B access units / NAL groups from ffmpeg stdout."""
    buf = bytearray()
    start_code = b"\x00\x00\x00\x01"
    while True:
        chunk = pipe.read(32768)
        if not chunk:
            break
        buf.extend(chunk)
        while True:
            idx1 = buf.find(start_code)
            if idx1 == -1:
                break
            idx2 = buf.find(start_code, idx1 + 4)
            if idx2 == -1:
                break
            nal = bytes(buf[idx1:idx2])
            del buf[:idx2]
            yield nal
    if buf:
        yield bytes(buf)


def build_ffmpeg_cmd(width: int, height: int, fps: int, bitrate: str, encoder: str, window_title: str | None):
    input_target = f"title={window_title}" if window_title else "desktop"
    cmd = [
        "ffmpeg",
        "-hide_banner",
        "-loglevel", "error",
        "-f", "gdigrab",
        "-framerate", str(fps),
        "-i", input_target,
        "-vf", f"scale={width}:{height}",
        "-pix_fmt", "yuv420p",
    ]
    if encoder == "nvenc":
        cmd += [
            "-c:v", "h264_nvenc",
            "-preset", "p1",
            "-tune", "ull",
            "-zerolatency", "1",
            "-rc", "cbr",
            "-b:v", bitrate,
            "-g", str(fps),
        ]
    else:
        cmd += [
            "-c:v", "libx264",
            "-preset", "ultrafast",
            "-tune", "zerolatency",
            "-b:v", bitrate,
            "-g", str(fps),
        ]
    cmd += ["-f", "h264", "pipe:1"]
    return cmd


def main():
    parser = argparse.ArgumentParser(description="CardboardSteamVR PC Video Streamer")
    parser.add_argument("--port", type=int, default=9944, help="TCP video port (default 9944)")
    parser.add_argument("--width", type=int, default=1920, help="Stream width (default 1920)")
    parser.add_argument("--height", type=int, default=1080, help="Stream height (default 1080)")
    parser.add_argument("--fps", type=int, default=60, help="Target FPS (default 60)")
    parser.add_argument("--bitrate", default="12M", help="Video bitrate (default 12M)")
    parser.add_argument("--encoder", choices=["nvenc", "x264"], default="nvenc", help="H.264 encoder")
    parser.add_argument("--window", default=None, help="Optional window title (e.g. 'VR View')")
    args = parser.parse_args()

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", args.port))
    srv.listen(1)

    print("=== CardboardSteamVR Streamer ===")
    print(f"Listening on port {args.port} ({args.width}x{args.height} @ {args.fps}fps, {args.encoder})")
    print("Your PC IPs (use Tailscale 100.x.x.x for Azure):", ", ".join(get_local_ips()) or "unknown")
    print("Waiting for Vivo V30 / Android app to connect...")

    while True:
        conn, addr = srv.accept()
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        print(f"Client connected from {addr[0]}:{addr[1]}")
        ff_cmd = build_ffmpeg_cmd(args.width, args.height, args.fps, args.bitrate, args.encoder, args.window)
        proc = subprocess.Popen(ff_cmd, stdout=subprocess.PIPE, stderr=sys.stderr)
        try:
            conn.sendall(struct.pack(">II", args.width, args.height))
            for frame in iter_h264_frames(proc.stdout):
                conn.sendall(struct.pack(">I", len(frame)) + frame)
        except (BrokenPipeError, ConnectionResetError, OSError) as exc:
            print(f"Client disconnected: {exc}")
        finally:
            proc.terminate()
            proc.wait()
            conn.close()
            print("Waiting for next connection...")


if __name__ == "__main__":
    main()
