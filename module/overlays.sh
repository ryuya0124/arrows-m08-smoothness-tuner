#!/system/bin/sh
# 純正ファイルの検証・加工と、モジュールが所有するバインドマウントの管理。
SRC_THERMAL=/vendor/etc/thermal/thermal.conf
SRC_APPOPT=/product/etc/app_opt_config-fuji.xml
STOCK_THERMAL="$MODDIR/thermal_stock.conf"
STOCK_APPOPT="$MODDIR/app_opt_stock.xml"
MOD_THERMAL="$MODDIR/thermal_safe.conf"
MOD_APPOPT="$MODDIR/app_opt_safe.xml"

validate_stock() {
    [ -s "$2" ] || return 1
    case "$1" in
        thermal)
            grep -Eq 'HW_protection[[:space:]]*=[[:space:]]*enabled' "$2" &&
                grep -Fq 'threshold= [10000, 36000, 38000, 40000, 42000, 46000, 48000]' "$2" &&
                grep -Fq 'freq= [2850000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000]' "$2" &&
                grep -Fq 'freq= [3050000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000]' "$2" &&
                grep -Fq 'freq= [1800000, 1500000, 1200000]' "$2" ;;
        app_opt)
            grep -Fq '>0, 1800000, 4, 2400000, 7, 2400000<' "$2" &&
                grep -Fq '>0, 1800000, 4, 2300000, 7, 2300000<' "$2" &&
                grep -Fq '<limit rr="90"/>' "$2" &&
                awk '
                    !root && match($0, /<[A-Za-z_][A-Za-z0-9_.:-]*/) {
                        root = substr($0, RSTART + 1, RLENGTH - 1)
                    }
                    NF { last = $0 }
                    END { exit !(root && index(last, "</" root ">")) }
                ' "$2" ;;
        *) return 1 ;;
    esac
}

# 各しきい値配列の行番号、位置、42℃以上の値をすべて照合する。
validate_high_stages() {
    awk '
        /threshold[[:space:]]*=/ {
            line = $0
            while (match(line, /\[[^]]*\]/)) {
                values = substr(line, RSTART + 1, RLENGTH - 2)
                line = substr(line, RSTART + RLENGTH)
                count = split(values, stages, ",")
                for (i = 1; i <= count; ++i) {
                    if (stages[i] + 0 >= 42000) {
                        signature[FILENAME] = signature[FILENAME] FNR ":" i ":" stages[i] ";"
                    }
                }
            }
        }
        END { exit !(signature[ARGV[1]] != "" && signature[ARGV[1]] == signature[ARGV[2]]) }
    ' "$1" "$2"
}

build_thermal() {
    validate_stock thermal "$1" || return 1
    # 36/38/40℃だけを各1℃緩和し、直後の42℃を超えないようにする。
    sed -e 's/freq= \[1800000, 1500000, 1200000\]/freq= [2200000, 1500000, 1200000]/' \
        -e 's/threshold= \[10000, 36000, 38000, 40000, 42000, 46000, 48000\]/threshold= [10000, 37000, 39000, 41000, 42000, 46000, 48000]/g' \
        -e 's/freq= \[2850000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000\]/freq= [3200000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000]/' \
        -e 's/freq= \[3050000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000\]/freq= [3350000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000]/' \
        "$1" > "$2" && validate_high_stages "$1" "$2"
}

build_app_opt() {
    local cpu_rule='' rate_rule=''
    if [ "$app_opt_cpu_unlock" = 1 ]; then
        cpu_rule='s/>0, 1800000, 4, \(2[34]00000\), 7, \1</>0, 2200000, 4, 3200000, 7, 3350000</'
    fi
    if [ "$app_opt_rr_unlock" = 1 ]; then
        rate_rule='s|<limit rr="90"/>|<limit rr="120"/>|'
    fi
    sed -e "$cpu_rule" -e "$rate_rule" "$1" > "$2" && [ -s "$2" ]
}

mounted() {
    grep -Fq " $1 " /proc/1/mountinfo
}

own_mount() {
    [ -f "$2" ] && [ "/proc/1/root$1" -ef "$2" ]
}

unmount_owned() {
    mounted "$1" || return 0
    own_mount "$1" "$2" || return 1
    nsenter -t 1 -m -- umount "$1"
}

stock_hash() {
    local digest
    digest=$(sha256sum "$1") || return 1
    printf '%s\n' "${digest%% *}"
}

refresh_stock() {
    local kind="$1" source="$2" stock="$3" candidate="$3.tmp.$$" digest
    # 未マウント時は毎回 PID 1 から取得し直し、OTA やキャッシュ破損を検出する。
    nsenter -t 1 -m -- cat "$source" > "$candidate" || return 1
    validate_stock "$kind" "$candidate" || return 1
    digest=$(stock_hash "$candidate") || return 1
    if [ -s "$stock" ] && [ "$(cat "$stock.sha256" 2>/dev/null)" = "$digest" ] &&
        cmp -s "$candidate" "$stock"; then
        rm -f "$candidate"
        return
    fi
    printf '%s\n' "$digest" > "$stock.sha256.tmp.$$" &&
        chmod 0644 "$candidate" &&
        mv -f "$candidate" "$stock" &&
        mv -f "$stock.sha256.tmp.$$" "$stock.sha256"
}

install_overlay() {
    local kind="$1" source="$2" stock="$3" overlay="$4" label="$5" candidate="$4.tmp.$$"
    if mounted "$source"; then
        own_mount "$source" "$overlay" || return 1
        # マウント先を純正としてコピーしない。キャッシュが壊れた場合だけ外して再取得する。
        if ! validate_stock "$kind" "$stock" ||
            [ "$(stock_hash "$stock")" != "$(cat "$stock.sha256" 2>/dev/null)" ]; then
            unmount_owned "$source" "$overlay" || return 1
        fi
    fi
    if ! mounted "$source"; then
        refresh_stock "$kind" "$source" "$stock" || return 1
    fi
    case "$kind" in
        thermal) build_thermal "$stock" "$candidate" || return 1 ;;
        app_opt) build_app_opt "$stock" "$candidate" || return 1 ;;
        *) return 1 ;;
    esac
    if mounted "$source" && cmp -s "$candidate" "$overlay"; then
        rm -f "$candidate"
        return
    fi
    chmod 0644 "$candidate" && chcon "$label" "$candidate" &&
        unmount_owned "$source" "$overlay" &&
        mv -f "$candidate" "$overlay" &&
        nsenter -t 1 -m -- mount --bind "$overlay" "$source" || return 1
    overlay_changed=1
}

restart_thermal() {
    stop thermal_core || failed "thermal_core 停止"
    stop vendor.mtkpower-service.mediatek || failed "電力サービス停止"
    sleep 0.3
    start vendor.mtkpower-service.mediatek || failed "電力サービス起動"
    sleep 0.6
    start thermal_core || failed "thermal_core 起動"
    sleep 0.8
}

apply_overlays() {
    local overlay_changed=0
    if [ "$thermal_cap_relax" = 1 ]; then
        if install_overlay thermal "$SRC_THERMAL" "$STOCK_THERMAL" "$MOD_THERMAL" u:object_r:vendor_configs_file:s0; then
            [ "$overlay_changed" = 0 ] || restart_thermal
            write_val /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2200000
            write_val /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 3200000
            write_val /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 3350000
        else
            failed "サーマル設定の取得・検証・適用"
        fi
    elif mounted "$SRC_THERMAL" && own_mount "$SRC_THERMAL" "$MOD_THERMAL"; then
        if unmount_owned "$SRC_THERMAL" "$MOD_THERMAL"; then
            restart_thermal
        else
            failed "サーマル設定の解除"
        fi
    fi
    if [ "$app_opt_cpu_unlock" = 1 ] || [ "$app_opt_rr_unlock" = 1 ]; then
        install_overlay app_opt "$SRC_APPOPT" "$STOCK_APPOPT" "$MOD_APPOPT" u:object_r:system_file:s0 ||
            failed "app_opt の取得・検証・適用"
    elif mounted "$SRC_APPOPT" && own_mount "$SRC_APPOPT" "$MOD_APPOPT"; then
        unmount_owned "$SRC_APPOPT" "$MOD_APPOPT" || failed "app_opt の解除"
    fi
}
