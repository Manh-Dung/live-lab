#!/usr/bin/env python3
"""Minimal two-client probe for LiveKit topic `livelab-interaction` (v=1).

Usage (only when Development Token Server is enabled for closed testing):
  uv run --offline --with livekit python3 scripts/interaction_probe.py <sandbox_id> [room_name] [listen_sec] [--storm-rate 100 --storm-sec 5]

Never prints or stores tokens.
"""

import argparse
import asyncio
import json
import sys
import time
import urllib.request
import uuid

from livekit import rtc

SANDBOX_ENDPOINT = "https://cloud-api.livekit.io/api/sandbox/connection-details"
TOPIC = "livelab-interaction"


def fetch_connection(sandbox_id: str, room_name: str, identity: str) -> dict:
    payload = json.dumps({
        "room_name": room_name,
        "participant_identity": identity,
        "participant_name": identity,
    }).encode("utf-8")
    req = urllib.request.Request(
        SANDBOX_ENDPOINT,
        data=payload,
        headers={
            "Content-Type": "application/json",
            "X-Sandbox-ID": sandbox_id,
            "User-Agent": "Mozilla/5.0",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


async def run(
    sandbox_id: str,
    room_name: str,
    listen_sec: float,
    storm_rate: int = 0,
    storm_sec: float = 0.0,
) -> None:
    conn = fetch_connection(sandbox_id, room_name, "mac-interaction-probe")
    room = rtc.Room()
    received = []

    @room.on("data_received")
    def on_data(packet: rtc.DataPacket):
        if packet.topic != TOPIC:
            return
        sender = packet.participant.identity if packet.participant else "unknown"
        try:
            body = json.loads(packet.data.decode("utf-8"))
        except Exception as exc:
            received.append({"sender": sender, "error": str(exc)})
            return
        received.append({"sender": sender, "topic": packet.topic, "payload": body})

    await room.connect(conn["serverUrl"], conn["participantToken"])
    sent = 0
    try:
        if storm_rate > 0 and storm_sec > 0:
            interval = 1.0 / float(storm_rate)
            total = int(storm_rate * storm_sec)
            start = time.monotonic()
            for idx in range(total):
                chat = json.dumps({
                    "v": 1,
                    "id": f"storm-{idx}-{uuid.uuid4().hex[:8]}",
                    "kind": "CHAT",
                    "text": f"storm {idx}",
                    "count": 1,
                }).encode("utf-8")
                await room.local_participant.publish_data(chat, reliable=True, topic=TOPIC)
                sent += 1
                target = start + (idx + 1) * interval
                delay = target - time.monotonic()
                if delay > 0:
                    await asyncio.sleep(delay)
            elapsed = time.monotonic() - start
            print(json.dumps({"mode": "storm", "sent": sent, "elapsed_sec": round(elapsed, 3), "actual_rate": round(sent / max(elapsed, 0.001), 1)}))
        else:
            chat = json.dumps({
                "v": 1,
                "id": str(uuid.uuid4()),
                "kind": "CHAT",
                "text": "probe-chat-10e",
                "count": 1,
            }).encode("utf-8")
            heart = json.dumps({
                "v": 1,
                "id": str(uuid.uuid4()),
                "kind": "HEART",
                "text": "",
                "count": 3,
            }).encode("utf-8")
            await room.local_participant.publish_data(chat, reliable=True, topic=TOPIC)
            await room.local_participant.publish_data(heart, reliable=False, topic=TOPIC)
            sent = 2
        await asyncio.sleep(listen_sec)
    finally:
        await room.disconnect()

    if storm_rate <= 0:
        print(json.dumps({"sent": sent, "received": received}, ensure_ascii=False))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sandbox_id")
    parser.add_argument("room_name", nargs="?", default="live-lab-10e")
    parser.add_argument("listen_sec", nargs="?", type=float, default=10.0)
    parser.add_argument("--storm-rate", type=int, default=0, help="messages per second for 10D storm test")
    parser.add_argument("--storm-sec", type=float, default=0.0, help="duration in seconds for 10D storm test")
    args = parser.parse_args()
    asyncio.run(run(args.sandbox_id, args.room_name, args.listen_sec, args.storm_rate, args.storm_sec))


if __name__ == "__main__":
    main()
