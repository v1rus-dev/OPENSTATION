#pragma once
// M0 LED-screen glyphs for trigger_task_icon(custom_pixels). The full pictogram set is M2a.
// Format: rows separated by '|', 25 columns x 16 rows, '.' = off, 'w' = white (see FramebufferHw custom pixels).
namespace openstation {

// Padlock: shackle (rows 1-5), body (rows 6-13), keyhole (rows 8-10).
inline constexpr const char* kLockGlyph25x16 =
    "........................."
    "|........................."
    "|..........wwwww.........."
    "|.........w.....w........."
    "|.........w.....w........."
    "|.........w.....w........."
    "|.......wwwwwwwwwww......."
    "|.......wwwwwwwwwww......."
    "|.......wwwww.wwwww......."
    "|.......wwww...wwww......."
    "|.......wwwww.wwwww......."
    "|.......wwwww.wwwww......."
    "|.......wwwwwwwwwww......."
    "|.......wwwwwwwwwww......."
    "|........................."
    "|.........................";
} // namespace openstation
