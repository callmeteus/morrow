// SPDX-License-Identifier: MIT

#include "swipekb/swipe_loops.hpp"

#include <algorithm>
#include <cmath>

namespace swipekb {

namespace {

constexpr float kPi = 3.14159265f;
constexpr float kClose = 0.35f;     // key widths between the two ends of a closed turn
constexpr float kMinLength = 0.9f;  // shorter turns are finger jitter
constexpr float kMaxSize = 1.15f;   // wider ones go around other letters
constexpr float kMinTurn = 1.65f * kPi;
constexpr float kKeyReach = 0.95f;

struct Pt { float x, y; };

float distance(const Pt &a, const Pt &b) { return std::hypot(a.x - b.x, a.y - b.y); }

}

SwipeLoops findLoops(const std::vector<SwipePoint> &trace, const SwipeLayout &layout, float aspect) {
    SwipeLoops out;
    const float u = layout.unit();
    std::vector<Pt> p;
    std::vector<size_t> from;
    for (size_t i = 0; i < trace.size(); ++i) {
        const Pt q{trace[i].x * u, trace[i].y * u * aspect};
        // Steps this small have no reliable direction.
        if (!p.empty() && distance(q, p.back()) < 0.06f) continue;
        p.push_back(q);
        from.push_back(i);
    }
    size_t copied = 0;
    for (size_t i = 0; i + 4 < p.size(); ++i) {
        float length = 0, turn = 0;
        float x0 = p[i].x, x1 = x0, y0 = p[i].y, y1 = y0;
        size_t end = 0;
        for (size_t j = i + 1; j < p.size(); ++j) {
            length += distance(p[j], p[j - 1]);
            x0 = std::min(x0, p[j].x); x1 = std::max(x1, p[j].x);
            y0 = std::min(y0, p[j].y); y1 = std::max(y1, p[j].y);
            if (x1 - x0 > kMaxSize || y1 - y0 > kMaxSize) break;
            if (j >= i + 2) {
                const float a = std::atan2(p[j].y - p[j - 1].y, p[j].x - p[j - 1].x)
                        - std::atan2(p[j - 1].y - p[j - 2].y, p[j - 1].x - p[j - 2].x);
                turn += std::remainder(a, 2 * kPi);
            }
            // Signed turns: going back and forth cancels out, only a real circle adds up.
            if (length > kMinLength && std::fabs(turn) > kMinTurn && distance(p[i], p[j]) < kClose) { end = j; break; }
        }
        if (end == 0) continue;
        const Pt c{(x0 + x1) / 2, (y0 + y1) / 2};
        int key = -1;
        float best = kKeyReach;
        for (size_t k = 0; k < layout.size(); ++k) {
            const float d = distance(c, {layout.keys()[k].cx * u, layout.keys()[k].cy * u * aspect});
            if (d < best) { best = d; key = int(k); }
        }
        if (key < 0) continue;
        out.trace.insert(out.trace.end(), trace.begin() + copied, trace.begin() + from[i]);
        SwipePoint centre = trace[from[i]];
        centre.x = c.x / u;
        centre.y = c.y / u / aspect;
        // Circling the same key twice still means one doubled letter.
        const bool again = !out.keys.empty() && out.keys.back() == key && from[i] - copied < 4;
        out.trace.push_back(centre);
        if (!again) out.keys.push_back(key);
        copied = from[end] + 1;
        i = end;
    }
    if (!out.keys.empty()) out.trace.insert(out.trace.end(), trace.begin() + copied, trace.end());
    return out;
}

bool SwipeLoops::matches(std::string_view word, const SwipeLayout &layout, float aspect) const {
    std::vector<int> doubled;
    int previous = -1;
    for (char32_t c : decodeUtf8(word)) {
        const int k = layout.keyOf(foldChar(c));
        if (k >= 0 && k == previous) doubled.push_back(k);
        previous = k;
    }
    const float u = layout.unit();
    size_t next = 0;
    for (int k : doubled) {
        if (next == keys.size()) break;
        const auto &a = layout.keys()[k], &b = layout.keys()[keys[next]];
        if (std::hypot((a.cx - b.cx) * u, (a.cy - b.cy) * u * aspect) < 1.05f) ++next;
    }
    return next == keys.size();
}

}
