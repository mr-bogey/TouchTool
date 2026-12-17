// 两个目标函数共用循环体，UDOT 指令仅在开启 dotprod 的函数内编译。
    RowStats out;
    auto tol = vdupq_n_u8(tolerance);
    while (width >= 16) {
        uint32x4_t sum[3]{}, square[3]{}, dot[3]{}, sad[3]{}, ssd[3]{};
        uint32x4_t pixels{}, candidates{};
        int n = std::min(width, 4096) & ~15;
        for (int i = 0; i < n; i += 16) {
            auto left = vld4q_u8(a + 4 * i);
            auto right = vld4q_u8(b + 4 * i);
            auto mask = vcgtq_u8(right.val[3], vdupq_n_u8(127));
            auto ok = mask;
            for (int c = 0; c < 3; ++c) {
                auto x = vandq_u8(left.val[c], mask), y = vandq_u8(right.val[c], mask);
                auto d = vabdq_u8(x, y);
                sum[c] = vpadalq_u16(sum[c], vpaddlq_u8(x));
                sad[c] = vpadalq_u16(sad[c], vpaddlq_u8(d));
                if constexpr (useDot) {
                    square[c] = vdotq_u32(square[c], x, x);
                    dot[c] = vdotq_u32(dot[c], x, y);
                    ssd[c] = vdotq_u32(ssd[c], d, d);
                } else {
                    square[c] = multiplyAdd(square[c], x, x);
                    dot[c] = multiplyAdd(dot[c], x, y);
                    ssd[c] = multiplyAdd(ssd[c], d, d);
                }
                ok = vandq_u8(ok, vcleq_u8(d, tol));
            }
            pixels = vpadalq_u16(pixels, vpaddlq_u8(vshrq_n_u8(mask, 7)));
            candidates = vpadalq_u16(candidates, vpaddlq_u8(vshrq_n_u8(ok, 7)));
        }
        for (int c = 0; c < 3; ++c) {
            out.sum[c] += vaddlvq_u32(sum[c]);
            out.square[c] += vaddlvq_u32(square[c]);
            out.sad[c] += vaddlvq_u32(sad[c]);
            out.ssd[c] += vaddlvq_u32(ssd[c]);
            out.dot[c] += vaddlvq_u32(dot[c]);
        }
        out.pixels += vaddlvq_u32(pixels);
        out.candidates += vaddlvq_u32(candidates);
        width -= n;
        a += n * 4;
        b += n * 4;
    }
    if (width) out.add(plainStats(a, b, width, tolerance));
    return out;
