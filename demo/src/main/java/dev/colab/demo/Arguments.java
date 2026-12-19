package dev.colab.demo;

import java.util.*;

final class Arguments {
    // Parse quotes without invoking a shell or expanding variables.
    static String[] parse(String line) {
        List<String> args = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        char quote = 0;
        boolean pending = false;
        for (int i=0; i<line.length(); i++) {
            char c = line.charAt(i);
            if (quote == 0 && Character.isWhitespace(c)) {
                if (pending) args.add(token.toString());
                pending = false;
                token.setLength(0);
                continue;
            }
            pending = true;
            if (c == '\\' && quote != '\'' && i+1 < line.length()) token.append(line.charAt(++i));
            else if (quote != 0 && c == quote) quote = 0;
            else if (quote == 0 && (c == '"' || c == '\'')) quote = c;
            else token.append(c);
        }
        if (quote != 0) throw new IllegalArgumentException("引号未闭合");
        if (pending) args.add(token.toString());
        if (!args.isEmpty() && args.get(0).equals("colab")) args.remove(0);
        if (args.isEmpty()) args.add("--help");
        return args.toArray(new String[0]);
    }
}
