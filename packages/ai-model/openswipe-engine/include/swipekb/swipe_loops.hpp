// SPDX-License-Identifier: MIT
#pragma once

#include <string_view>
#include <vector>

#include "swipekb/swipe_layout.hpp"
#include "swipekb/swipe_net.hpp"

namespace swipekb {

// gti.dev: a circle drawn on a key means "this letter twice", as in SSH: circle the S, then go to H.
struct SwipeLoops {
    std::vector<SwipePoint> trace;   // the swipe with every circle replaced by its centre
    std::vector<int> keys;           // key under each circle, in order

    bool empty() const { return keys.empty(); }
    // True when the word doubles a letter on, or right next to, every circled key.
    bool matches(std::string_view word, const SwipeLayout &layout, float aspect) const;
};

// Finds small closed turns in the swipe. `aspect` is the height of the letter area divided by its width.
SwipeLoops findLoops(const std::vector<SwipePoint> &trace, const SwipeLayout &layout, float aspect);

}
