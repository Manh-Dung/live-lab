#!/usr/bin/env python3
"""Minimal two-client probe for LiveKit topic `livelab-interaction` (v=1).

Usage (only when Development Token Server is enabled for closed testing):
  uv run --offline --with livekit python3 scripts/interaction_probe.py <sandbox_id> [room_name] [listen_sec]

Never prints or stores tokens.
"""

import asyncio
import json
import sys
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


async def run(sandbox_id: str, room_name: str, listen_sec: float) -> None:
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
    try:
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
        await asyncio.sleep(listen_sec)
    finally:
        await room.disconnect()

    print(json.dumps({"sent": 2, "received": received}, ensure_ascii=False))


def main() -> None:
    if len(sys.argv) < 2:
        print(__doc__.strip(), file=sys.stderr)
        sys.exit(2)
    sandbox_id = sys.argv[1]
    room_name = sys.argv[2] if len(sys.argv) > 2 else "live-lab-10e"
    listen_sec = float(sys.argv[3]) if len(sys.argv) > 3 else 10.0
    asyncio.run(run(sandbox_id, room_name, listen_sec))


if __name__ == "__main__":
    main()
