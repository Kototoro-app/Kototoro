// Portable native contract test: no Apple frameworks, OCR, external model
// runtime, or downloaded art. From the repository root:
// c++ -std=c++17 -O3 -pthread -Wall -Wextra -Werror iosApp/Native/tests/SmartZoomSmoke.cpp iosApp/Native/KototoroSmartZoom.cpp app/src/main/cpp/smartzoom/smart_zoom.cpp -o /tmp/kototoro-smartzoom-smoke
// /tmp/kototoro-smartzoom-smoke app/src/pure/assets/models/smart_zoom.weights
#include "../include/KototoroSmartZoom.h"

#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <fstream>
#include <iostream>
#include <iterator>
#include <string>
#include <vector>

namespace {
constexpr int W = 416, H = 704;
using Pixels = std::vector<uint8_t>;

void ellipse(Pixels &p, int cx, int cy, int rx, int ry, uint8_t color) {
    for(int y = std::max(0, cy - ry); y < std::min(H, cy + ry + 1); ++y)
        for(int x = std::max(0, cx - rx); x < std::min(W, cx + rx + 1); ++x) {
            const float dx = float(x - cx) / rx;
            const float dy = float(y - cy) / ry;
            if (dx*dx + dy*dy <= 1) p[y*W+x] = color;
        }
}

// Hand-built 5x7 raster alphabet for synthetic lettering (three pixel scale).
constexpr const char *glyph(char c) {
    switch(c) {
        case 'A': return "01110100011000111111100011000110001";
        case 'E': return "11111100001000011110100001000011111";
        case 'F': return "11111100001000011110100001000010000";
        case 'G': return "01110100011000010111100011000101110";
        case 'H': return "10001100011000111111100011000110001";
        case 'I': return "11111001000010000100001000010011111";
        case 'L': return "10000100001000010000100001000011111";
        case 'O': return "01110100011000110001100011000101110";
        case 'R': return "11110100011000111110101001001010001";
        case 'T': return "11111001000010000100001000010000100";
        case 'U': return "10001100011000110001100011000101110";
        case 'Y': return "10001100010101000100001000010000100";
        default: return "00000000000000000000000000000000000";
    }
}

void lettering(Pixels &p, const std::string &s, int centerX, int y) {
    constexpr int scale = 3, advance = 18;
    int x = centerX - int(s.size()) * advance / 2;
    for (char c : s) {
        const char *g = glyph(c);
        for (int gy = 0; gy < 7; ++gy) for (int gx = 0; gx < 5; ++gx) if (g[gy*5+gx]=='1')
            for (int py = 0; py < scale; ++py) for (int px = 0; px < scale; ++px)
                p[(y+gy*scale+py)*W+x+gx*scale+px]=0;
        x += advance;
    }
}

Pixels fixture() {
    Pixels pixels(W*H,235);
    for (int x = 10; x < W-10; ++x) for (int y : {10,11,350,351,692,693}) pixels[y*W+x]=0;
    for (int y = 10; y < H-10; ++y) for (int x : {10,11,404,405}) pixels[y*W+x]=0;
    ellipse(pixels,198,143,163,94,0); ellipse(pixels,198,143,160,91,255);
    ellipse(pixels,210,510,145,98,0); ellipse(pixels,210,510,142,95,255);
    lettering(pixels,"HELLO THERE",198,88);
    lettering(pixels,"HOW ARE YOU",198,127);
    lettering(pixels,"TODAY",198,166);
    lettering(pixels,"I FEEL GREAT",210,462);
    lettering(pixels,"LET US GO",210,508);
    return pixels;
}

bool contains(KotoZoomBox b, float x, float y) {
    return x >= b.hitX && x <= b.hitX+b.hitWidth && y >= b.hitY && y <= b.hitY+b.hitHeight;
}

bool normalized(float x, float y, float w, float h) {
    return x >= 0 && y >= 0 && w >= 0 && h >= 0 && x+w <= 1.0001 && y+h <= 1.0001;
}

} // namespace

int main(int argc, char **argv) {
    assert(argc == 2);
    std::ifstream stream(argv[1], std::ios::binary);
    std::vector<uint8_t> weights((std::istreambuf_iterator<char>(stream)), {});
    assert(!weights.empty());
    auto pixels = fixture();
    std::array<KotoZoomBox,600> boxes{};
    const auto detect = [&](const Pixels &p) {
        return kototoro_smart_zoom_detect(weights.data(),weights.size(),p.data(),W,H,boxes.data(),int(boxes.size()));
    };
    assert(kototoro_smart_zoom_detect(weights.data(),weights.size(),pixels.data(),31,H,boxes.data(),600)==-1);
    assert(kototoro_smart_zoom_detect(weights.data(),1,pixels.data(),W,H,boxes.data(),600)==-2);
    assert(kototoro_smart_zoom_detect(weights.data(),weights.size(),pixels.data(),2048,2048,boxes.data(),600)==-1);
    const int n=detect(pixels);
    assert(n>0 && n<=600);
    bool first=false, second=false;
    for (int i=0; i<n; ++i) {
        const auto b=boxes[i];
        assert(normalized(b.x,b.y,b.width,b.height));
        assert(normalized(b.hitX,b.hitY,b.hitWidth,b.hitHeight));
        assert(normalized(b.textX,b.textY,b.textWidth,b.textHeight));
        assert(normalized(b.outlineTextX,b.outlineTextY,b.outlineTextWidth,b.outlineTextHeight));
        if (b.isBalloon && b.textWidth > 0) {
            if (contains(b,.46f,.2f) && b.y < .15f && b.height > .15f) first=true;
            if (contains(b,.50f,.70f) && b.y > .5f && b.height > .15f) second=true;
        }
    }
    std::cout<<"targets="<<n<<" first="<<first<<" second="<<second<<std::endl;
    assert(first && second);
    assert(detect(Pixels(W*H,255)) == 0);

    // A small padded crop around an actual balloon with dark lettering. Its
    // opaque contour should contain ink, exclude outside pixels, and refuse
    // a blank, unenclosed crop rather than accidentally flooding the page.
    constexpr int w=192,h=128;
    Pixels crop(w*h,210), alpha(w*h);
    for(int y=0;y<h;++y)for(int x=0;x<w;++x) {
        const float dx=float(x-96)/75,dy=float(y-64)/47;
        const float r=dx*dx+dy*dy;
        if(r<=1)crop[y*w+x]=0;
        if(r<=.91f)crop[y*w+x]=255;
        if(y>48&&y<79&&x>52&&x<141&&x%9<3)crop[y*w+x]=0;
    }
    int ok=kototoro_smart_zoom_outline(crop.data(),w,h,21.f/w,17.f/h,150.f/w,94.f/h,
        52.f/w,48.f/h,89.f/w,31.f/h,alpha.data());
    assert(ok==1);
    assert(alpha[64*w+96]==255 && alpha[55*w+54]==255 && alpha[0]==0 && alpha[w*h-1]==0);
    for (int y=48; y<79; ++y) for (int x=52; x<141; ++x) assert(alpha[y*w+x]==255);

    std::fill(crop.begin(),crop.end(),255);
    assert(kototoro_smart_zoom_outline(crop.data(),w,h,21.f/w,17.f/h,150.f/w,94.f/h,
        52.f/w,48.f/h,89.f/w,31.f/h,alpha.data())==0);
    assert(kototoro_smart_zoom_outline(crop.data(),257,h,21.f/w,17.f/h,150.f/w,94.f/h,
        52.f/w,48.f/h,89.f/w,31.f/h,alpha.data())==0);
    std::cout<<"SmartZoom native smoke passed"<<std::endl;
}
