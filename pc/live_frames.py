"""Bounded continuous AVC decoder; no screen capture, commands, or network access.

0.42 : la derniere image decodee est conservee telle quelle et le JPEG n'est produit que
lorsqu'il est demande. L'ancien code en produisait un toutes les 250 ms au plus, ce qui
ajoutait jusqu'a 250 ms d'attente et encodait des images que personne ne lisait.
Une image peut aussi etre choisie par son heure de CAPTURE (after_pts) : une image arrivee
apres l'accuse d'un geste peut avoir ete capturee avant lui.
"""
import io
import queue
import threading
import time
from fractions import Fraction


class LiveFrames:
    def __init__(self):
        self.queue = queue.Queue(maxsize=12)
        self.lock = threading.Lock()
        self.encode_lock = threading.Lock()
        self.config = b""
        self.epoch = 0
        self.connected = False
        self.latest = None
        self.error = "awaiting_stream"
        self.dropped = 0
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self._decode, name="pixel-video-cache", daemon=True)
        self.thread.start()

    def begin(self):
        self._empty()
        with self.lock:
            self.epoch += 1
            self.config = b""
            self.connected = True
            self.latest = None
            self.error = "awaiting_keyframe"

    def end(self):
        with self.lock:
            self.connected = False
            self.latest = None
            self.epoch += 1
            self.error = "stream_disconnected"
        self._empty()

    def _empty(self):
        while True:
            try:
                self.queue.get_nowait()
            except queue.Empty:
                return

    def feed(self, kind, pts, data, sequence):
        received = time.monotonic()
        if kind == b"C":
            self._empty()
            with self.lock:
                self.config = bytes(data)
                self.epoch += 1
                self.latest = None
            return
        if kind not in (b"K", b"F"):
            return
        if self.queue.full():
            self._empty()
            with self.lock:
                self.epoch += 1
                self.latest = None
                self.dropped += 1
        with self.lock:
            item = (kind, pts, bytes(data), sequence, received, self.config, self.epoch)
        try:
            self.queue.put_nowait(item)
        except queue.Full:
            self.dropped += 1

    def _decode(self):
        try:
            import av
        except ImportError:
            self.error = "decoder_dependency_missing"
            return
        codec, epoch = None, -1
        pending = {}
        while not self.stop.is_set():
            try:
                kind, pts, data, seq, received, config, generation = self.queue.get(timeout=.2)
            except queue.Empty:
                continue
            if time.monotonic() - received > .8:
                codec = None
                continue
            try:
                if generation != epoch or codec is None:
                    if kind != b"K" or not config:
                        continue
                    codec = av.CodecContext.create("h264", "r")
                    codec.thread_count = 1
                    codec.extradata = config
                    codec.open()
                    epoch = generation
                    pending = {}
                packet = av.Packet(data)
                packet.pts = packet.dts = pts
                packet.time_base = Fraction(1, 1_000_000)
                pending[pts] = (seq, received)
                if len(pending) > 64:
                    del pending[next(iter(pending))]
                for frame in codec.decode(packet):
                    meta = pending.pop(frame.pts, None)
                    if meta is None or frame.is_corrupt:
                        continue
                    frame_seq, arrival = meta
                    if time.monotonic() - arrival > 1.2:
                        continue
                    with self.lock:
                        if generation == self.epoch and self.connected:
                            self.latest = dict(frame=frame, jpeg=None, sequence=frame_seq,
                                received_monotonic=arrival, decoded_monotonic=time.monotonic(),
                                source_pts_us=frame.pts, width=frame.width, height=frame.height)
                            self.error = ""
            except Exception as exc:
                codec = None
                with self.lock:
                    self.latest = None
                    self.error = type(exc).__name__

    def snapshot(self, max_age=1.5, after_sequence=-1, after_received=0, after_pts=-1):
        with self.lock:
            entry = self.latest
            if not self.connected or entry is None:
                return None
            age = time.monotonic() - entry["received_monotonic"]
            if (age > max_age or entry["sequence"] <= after_sequence
                    or entry["received_monotonic"] <= after_received
                    or (after_pts >= 0 and entry["source_pts_us"] <= after_pts)):
                return None
            jpeg = entry["jpeg"]
        if jpeg is None:
            # Encodage a la demande, hors du verrou du decodeur ; une seule conversion a la fois.
            with self.encode_lock:
                jpeg = entry["jpeg"]
                if jpeg is None:
                    out = io.BytesIO()
                    entry["frame"].to_image().save(out, "JPEG", quality=72)
                    jpeg = out.getvalue()
                    entry["jpeg"] = jpeg
        result = {k: v for k, v in entry.items() if k != "frame"}
        result["jpeg"] = jpeg
        result["age_ms"] = round(age * 1000, 1)
        return result

    def status(self):
        with self.lock:
            f = self.latest
            return dict(connected=self.connected, error=self.error, dropped=self.dropped,
                cached=f is not None, width=f["width"] if f else None, height=f["height"] if f else None,
                source_pts_us=f["source_pts_us"] if f else None,
                age_ms=round((time.monotonic()-f["received_monotonic"])*1000,1) if f else None)

    def close(self):
        self.end()
        self.stop.set()
        self.thread.join(timeout=2)
