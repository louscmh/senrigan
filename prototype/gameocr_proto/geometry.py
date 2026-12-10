"""Rotated boxes in image pixels: center (cx, cy), size (w, h), angle in degrees clockwise.

w is always the box's extent along its own x axis and h along its own y axis, both measured
before rotation. For a horizontal line the reading axis is x; for a vertical line it is y.
"""

from __future__ import annotations

import math
from dataclasses import dataclass


@dataclass(frozen=True)
class Box:
    cx: float
    cy: float
    w: float
    h: float
    angle: float = 0.0  # degrees, clockwise (image y points down)

    def to_json(self) -> dict:
        return {k: round(v, 2) for k, v in
                (("cx", self.cx), ("cy", self.cy), ("w", self.w), ("h", self.h), ("angle", self.angle))}

    @staticmethod
    def from_json(d: dict) -> "Box":
        return Box(d["cx"], d["cy"], d["w"], d["h"], d.get("angle", 0.0))

    def to_local(self, x: float, y: float) -> tuple[float, float]:
        """Point in the box's own frame: origin at the center, axes rotated with the box."""
        a = math.radians(self.angle)
        dx, dy = x - self.cx, y - self.cy
        return dx * math.cos(a) + dy * math.sin(a), -dx * math.sin(a) + dy * math.cos(a)

    def from_local(self, u: float, v: float) -> tuple[float, float]:
        a = math.radians(self.angle)
        return self.cx + u * math.cos(a) - v * math.sin(a), self.cy + u * math.sin(a) + v * math.cos(a)

    def corners(self) -> list[tuple[float, float]]:
        hw, hh = self.w / 2, self.h / 2
        return [self.from_local(u, v) for u, v in ((-hw, -hh), (hw, -hh), (hw, hh), (-hw, hh))]

    def distance(self, x: float, y: float) -> float:
        """0 inside the box, otherwise the distance to its nearest edge."""
        u, v = self.to_local(x, y)
        du = max(abs(u) - self.w / 2, 0.0)
        dv = max(abs(v) - self.h / 2, 0.0)
        return math.hypot(du, dv)

    def sub_box(self, axis: str, start: float, end: float) -> "Box":
        """Slice [start, end] (fractions 0..1) along the box's local 'x' or 'y' axis."""
        if axis == "x":
            u = (start + end) / 2 * self.w - self.w / 2
            cx, cy = self.from_local(u, 0)
            return Box(cx, cy, (end - start) * self.w, self.h, self.angle)
        v = (start + end) / 2 * self.h - self.h / 2
        cx, cy = self.from_local(0, v)
        return Box(cx, cy, self.w, (end - start) * self.h, self.angle)
