package com.jlshell.ui.view;

/** Builds the read-only process collection shared by CPU and memory details. */
final class MonitorProcessCommand {
    private MonitorProcessCommand() {}

    static String build(boolean memory) {
        int sortColumn = memory ? 5 : 3;
        return """
                jl_processes="$(
                    command ps -A -o pid= -o user= -o pcpu= -o pmem= -o rss= -o comm= 2>/dev/null |
                        awk 'NF >= 6 && $1 ~ /^[0-9]+$/ && $3 ~ /^[0-9.]+$/ &&
                             $4 ~ /^[0-9.]+$/ && $5 ~ /^[0-9]+$/ { print }'
                )"
                if [ -z "$jl_processes" ]; then
                    jl_processes="$(
                        command ps aux 2>/dev/null |
                            awk 'NF >= 11 && $2 ~ /^[0-9]+$/ && $3 ~ /^[0-9.]+$/ &&
                                 $4 ~ /^[0-9.]+$/ && $6 ~ /^[0-9]+$/ {
                                     printf "%%s %%s %%s %%s %%s", $2, $1, $3, $4, $6
                                     for (i = 11; i <= NF; i++) printf " %%s", $i
                                     printf "\\n"
                                 }'
                    )"
                fi
                jl_sort_column=%d
                if [ -z "$jl_processes" ]; then
                    # BusyBox may support RSS without exposing per-process CPU or memory percentages.
                    jl_processes="$(
                        command ps -o pid,user,rss,comm 2>/dev/null |
                            awk 'NF >= 4 && $1 ~ /^[0-9]+$/ && tolower($3) ~ /^[0-9]+([.][0-9]+)?[kmg]?$/ {
                                     rss = $3 + 0
                                     unit = tolower(substr($3, length($3)))
                                     if (unit == "m") rss *= 1024
                                     if (unit == "g") rss *= 1024 * 1024
                                     printf "%%s %%s - - %%.0f", $1, $2, rss
                                     for (i = 4; i <= NF; i++) printf " %%s", $i
                                     printf "\\n"
                                 }'
                    )"
                    jl_sort_column=5
                fi
                if [ -n "$jl_processes" ]; then
                    printf '%%s\\n' "$jl_processes" |
                        awk -v column="$jl_sort_column" '
                            {
                                score = $column + 0
                                for (i = 1; i <= 10; i++) {
                                    if (!(i in rows) || score > scores[i]) {
                                        for (j = 10; j > i; j--) {
                                            if ((j - 1) in rows) {
                                                rows[j] = rows[j - 1]
                                                scores[j] = scores[j - 1]
                                            }
                                        }
                                        rows[i] = $0
                                        scores[i] = score
                                        break
                                    }
                                }
                            }
                            END { for (i = 1; i in rows; i++) print rows[i] }'
                fi
                """.formatted(sortColumn);
    }
}
