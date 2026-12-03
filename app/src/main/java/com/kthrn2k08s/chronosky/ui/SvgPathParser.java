package com.kthrn2k08s.chronosky.ui;

import android.graphics.Path;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight SVG path parser supporting M, L, C, Q, and Z commands into android.graphics.Path.
 */
public final class SvgPathParser {

    private SvgPathParser() {
    }

    public static Path parse(String svgPath) {
        Path path = new Path();
        if (svgPath == null || svgPath.isEmpty()) {
            return path;
        }

        List<String> tokens = tokenize(svgPath);
        int i = 0;
        char cmd = 'M';
        while (i < tokens.size()) {
            String tok = tokens.get(i);
            if (isCommand(tok)) {
                cmd = tok.charAt(0);
                i++;
                if (cmd == 'Z' || cmd == 'z') {
                    path.close();
                }
                continue;
            }

            switch (cmd) {
                case 'M':
                    if (i + 1 < tokens.size()) {
                        path.moveTo(Float.parseFloat(tokens.get(i)), Float.parseFloat(tokens.get(i + 1)));
                        i += 2;
                        cmd = 'L';
                    } else {
                        i = tokens.size();
                    }
                    break;
                case 'L':
                    if (i + 1 < tokens.size()) {
                        path.lineTo(Float.parseFloat(tokens.get(i)), Float.parseFloat(tokens.get(i + 1)));
                        i += 2;
                    } else {
                        i = tokens.size();
                    }
                    break;
                case 'C':
                    if (i + 5 < tokens.size()) {
                        path.cubicTo(
                                Float.parseFloat(tokens.get(i)), Float.parseFloat(tokens.get(i + 1)),
                                Float.parseFloat(tokens.get(i + 2)), Float.parseFloat(tokens.get(i + 3)),
                                Float.parseFloat(tokens.get(i + 4)), Float.parseFloat(tokens.get(i + 5))
                        );
                        i += 6;
                    } else {
                        i = tokens.size();
                    }
                    break;
                case 'Q':
                    if (i + 3 < tokens.size()) {
                        path.quadTo(
                                Float.parseFloat(tokens.get(i)), Float.parseFloat(tokens.get(i + 1)),
                                Float.parseFloat(tokens.get(i + 2)), Float.parseFloat(tokens.get(i + 3))
                        );
                        i += 4;
                    } else {
                        i = tokens.size();
                    }
                    break;
                default:
                    i++;
                    break;
            }
        }
        return path;
    }

    private static boolean isCommand(String token) {
        if (token.length() != 1) {
            return false;
        }
        char c = token.charAt(0);
        return c == 'M' || c == 'L' || c == 'C' || c == 'Q' || c == 'Z'
                || c == 'm' || c == 'l' || c == 'c' || c == 'q' || c == 'z';
    }

    private static List<String> tokenize(String d) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (c == ' ' || c == ',' || c == '\n' || c == '\r' || c == '\t') {
                if (cur.length() > 0) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
            } else if (c == 'M' || c == 'L' || c == 'C' || c == 'Q' || c == 'Z'
                    || c == 'm' || c == 'l' || c == 'c' || c == 'q' || c == 'z') {
                if (cur.length() > 0) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
                tokens.add(String.valueOf(c));
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            tokens.add(cur.toString());
        }
        return tokens;
    }
}
