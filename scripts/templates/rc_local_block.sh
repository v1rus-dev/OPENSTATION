# --- OPENSTATION DAEMON START ---
(
  ver_gt() {
    a="$1"
    b="$2"
    [ "$a" = "$b" ] && return 1
    a1=$(printf '%s' "$a" | cut -d. -f1)
    a2=$(printf '%s' "$a" | cut -d. -f2)
    a3=$(printf '%s' "$a" | cut -d. -f3)
    b1=$(printf '%s' "$b" | cut -d. -f1)
    b2=$(printf '%s' "$b" | cut -d. -f2)
    b3=$(printf '%s' "$b" | cut -d. -f3)
    : "${a1:=0}" "${a2:=0}" "${a3:=0}" "${b1:=0}" "${b2:=0}" "${b3:=0}"
    [ "$a1" -gt "$b1" ] 2>/dev/null && return 0
    [ "$a1" -lt "$b1" ] 2>/dev/null && return 1
    [ "$a2" -gt "$b2" ] 2>/dev/null && return 0
    [ "$a2" -lt "$b2" ] 2>/dev/null && return 1
    [ "$a3" -gt "$b3" ] 2>/dev/null && return 0
    return 1
  }

  w_data=0
  while [ $w_data -lt 20 ]; do
    [ -d /data/local ] && break
    w_data=$((w_data+1))
    sleep 1
  done

  OS_SYS=/system/openstation
  OS_DATA=/data/local/openstation
  mkdir -p "$OS_DATA" "$OS_DATA/lib" "$OS_DATA/models/ru-vosk-small" "$OS_DATA/backup"

  if [ -d "$OS_SYS" ]; then
    ROM_VER=$(cat "$OS_SYS/VERSION" 2>/dev/null | tr -d ' \r\n')
    [ -n "$ROM_VER" ] || ROM_VER="1.2.3"

    DATA_VER=""
    if [ -x "$OS_DATA/openstationd" ]; then
      DATA_VER=$(LD_LIBRARY_PATH="$OS_DATA/lib:/vendor/lib64:/system/lib64" "$OS_DATA/openstationd" --version 2>/dev/null | head -n 1 | sed 's/^openstationd[ ]*//' | tr -d ' \r\n')
    fi

    NEED_SEED_BIN=0
    if [ ! -x "$OS_DATA/openstationd" ] || [ ! -s "$OS_DATA/openstationd" ]; then
      if [ -x "$OS_DATA/openstationd.prev" ] && [ -s "$OS_DATA/openstationd.prev" ]; then
        cp -f "$OS_DATA/openstationd.prev" "$OS_DATA/openstationd.new"
        chmod 755 "$OS_DATA/openstationd.new"
        mv -f "$OS_DATA/openstationd.new" "$OS_DATA/openstationd"
      else
        NEED_SEED_BIN=1
      fi
    elif [ -n "$DATA_VER" ] && ver_gt "$ROM_VER" "$DATA_VER"; then
      NEED_SEED_BIN=1
    fi

    if [ "$NEED_SEED_BIN" -eq 1 ] && [ -f "$OS_SYS/openstationd" ]; then
      cp -f "$OS_SYS/openstationd" "$OS_DATA/openstationd.new"
      chmod 755 "$OS_DATA/openstationd.new"
      mv -f "$OS_DATA/openstationd.new" "$OS_DATA/openstationd"
      if [ -f "$OS_SYS/firmware_manifest.json" ]; then
        cp -f "$OS_SYS/firmware_manifest.json" "$OS_DATA/firmware_manifest.json"
        chmod 644 "$OS_DATA/firmware_manifest.json"
      fi
    elif [ ! -s "$OS_DATA/firmware_manifest.json" ] && [ -f "$OS_SYS/firmware_manifest.json" ]; then
      cp -f "$OS_SYS/firmware_manifest.json" "$OS_DATA/firmware_manifest.json"
      chmod 644 "$OS_DATA/firmware_manifest.json"
    fi

    for f in lib/libonnxruntime.so lib/libsherpa-onnx-c-api.so; do
      if [ -f "$OS_SYS/$f" ] && { [ ! -s "$OS_DATA/$f" ] || [ "$NEED_SEED_BIN" -eq 1 ]; }; then
        cp -f "$OS_SYS/$f" "$OS_DATA/$f"
        chmod 755 "$OS_DATA/$f"
      fi
    done

    for f in cacert.pem models/silero_vad.int8.onnx models/ru-vosk-small/encoder.int8.onnx models/ru-vosk-small/decoder.onnx models/ru-vosk-small/joiner.int8.onnx models/ru-vosk-small/tokens.txt; do
      if [ -f "$OS_SYS/$f" ] && { [ ! -s "$OS_DATA/$f" ] || [ "$NEED_SEED_BIN" -eq 1 ]; }; then
        cp -f "$OS_SYS/$f" "$OS_DATA/$f"
        chmod 644 "$OS_DATA/$f"
      fi
    done

    if [ -f "$OS_SYS/ym_app.tar.gz" ]; then
      SYS_YM_SZ=$(wc -c < "$OS_SYS/ym_app.tar.gz" 2>/dev/null | tr -d ' \r\n')
      CUR_YM_STAMP=$(cat "$OS_DATA/ym_app/.ym_stamp" 2>/dev/null | tr -d ' \r\n')
      if [ ! -f "$OS_DATA/ym_app/index.html" ] || [ "$CUR_YM_STAMP" != "$SYS_YM_SZ" ] || [ "$NEED_SEED_BIN" -eq 1 ]; then
        cp -f "$OS_SYS/ym_app.tar.gz" "$OS_DATA/ym_app.tar.gz"
        chmod 644 "$OS_DATA/ym_app.tar.gz"
        rm -rf "$OS_DATA/ym_app.new"
        mkdir -p "$OS_DATA/ym_app.new"
        if ! tar -xzf "$OS_DATA/ym_app.tar.gz" -C "$OS_DATA/ym_app.new" 2>/dev/null; then
          gzip -dc "$OS_DATA/ym_app.tar.gz" | tar -xf - -C "$OS_DATA/ym_app.new" 2>/dev/null || true
        fi
        if [ -f "$OS_DATA/ym_app.new/index.html" ]; then
          echo "$SYS_YM_SZ" > "$OS_DATA/ym_app.new/.ym_stamp"
          chmod -R a+rX "$OS_DATA/ym_app.new"
          rm -rf "$OS_DATA/ym_app"
          mv "$OS_DATA/ym_app.new" "$OS_DATA/ym_app"
        else
          rm -rf "$OS_DATA/ym_app.new"
        fi
      fi
    fi

    if [ ! -s "$OS_DATA/config.json" ] && [ -f "$OS_SYS/config.default.json" ]; then
      cp -f "$OS_SYS/config.default.json" "$OS_DATA/config.json"
      chmod 600 "$OS_DATA/config.json"
    fi
  fi

  w_bin=0
  while [ $w_bin -lt 30 ]; do
    [ -x "$OS_DATA/openstationd" ] && break
    w_bin=$((w_bin+1))
    sleep 1
  done
  if [ -x "$OS_DATA/openstationd" ] && [ -z "$(pidof openstationd 2>/dev/null)" ]; then
    export LD_LIBRARY_PATH="$OS_DATA/lib:/vendor/lib64:/system/lib64"
    "$OS_DATA/openstationd" </dev/null >"$OS_DATA/boot.log" 2>&1 &
  fi
) </dev/null >/dev/null 2>&1 &
(
  is_usb_adb_ok() {
    [ "$(getprop persist.sys.usb.config | tr -d '\r\n')" = "adb" ] || return 1
    [ "$(getprop sys.usb.config | tr -d '\r\n')" = "adb" ] || return 1
    [ "$(getprop sys.usb.state | tr -d '\r\n')" = "adb" ] || return 1
    [ "$(getprop init.svc.adbd | tr -d '\r\n')" = "running" ] || return 1
    [ "$(cat /config/usb_gadget/g1/idProduct 2>/dev/null | tr -d '\r\n ')" = "0x4e40" ] || return 1
    f1=$(readlink /config/usb_gadget/g1/configs/b.1/f1 2>/dev/null | tr -d '\r\n')
    case "$f1" in
      *ffs.adb) ;;
      *) return 1 ;;
    esac
    f2=$(readlink /config/usb_gadget/g1/configs/b.1/f2 2>/dev/null | tr -d '\r\n')
    [ -z "$f2" ] || return 1
    udc=$(cat /config/usb_gadget/g1/UDC 2>/dev/null | tr -d '\r\n ')
    [ -n "$udc" ] && [ "$udc" != "none" ] || return 1
    return 0
  }

  is_tcp_adb_listening() {
    for pfile in /proc/net/tcp6 /proc/net/tcp; do
      [ -r "$pfile" ] || continue
      while read -r _sl local_addr _rem_addr st _rest; do
        case "$local_addr:$st" in
          *:15B3:0A|*:15b3:0A) return 0 ;;
        esac
      done < "$pfile"
    done
    return 1
  }

  disable_wifi_power_save() {
    [ -x /system/bin/iw ] || return 0
    ps_out=$(/system/bin/iw dev wlan0 get power_save 2>/dev/null)
    case "$ps_out" in
      *": on"*) /system/bin/iw dev wlan0 set power_save off 2>/dev/null || true ;;
    esac
  }

  # ADB по TCP включается только при положительном маркере adb_tcp_enabled (его ведёт демон по network.wifiAdbEnabled
  # или создаёт deploy.ps1 -KeepWifiAdb). Без маркера сторож держит только USB-отладку.
  ensure_adb_props_and_gadget() {
    if [ -f /data/local/openstation/adb_tcp_enabled ]; then
      if [ "$(getprop persist.adb.tcp.port | tr -d '\r\n')" != "5555" ]; then
        setprop persist.adb.tcp.port 5555 2>/dev/null || true
      fi
      if [ "$(getprop service.adb.tcp.port | tr -d '\r\n')" != "5555" ]; then
        setprop service.adb.tcp.port 5555 2>/dev/null || true
      fi
      if [ "$(getprop persist.sys.usb.config | tr -d '\r\n')" != "adb" ]; then
        setprop persist.sys.usb.config adb 2>/dev/null || true
      fi
      [ -f /data/local/openstation/pause_usb_guard ] && return 0
      if ! is_usb_adb_ok || ! is_tcp_adb_listening; then
        sleep 2
        [ -f /data/local/openstation/pause_usb_guard ] && return 0
        if ! is_usb_adb_ok || ! is_tcp_adb_listening; then
          if is_usb_adb_ok && ! is_tcp_adb_listening; then
            stop adbd 2>/dev/null || true
            w=0
            while [ $w -lt 15 ]; do
              [ "$(getprop init.svc.adbd | tr -d '\r\n')" = "stopped" ] && break
              w=$((w+1))
              sleep 0.1
            done
            sleep 0.15
            setprop persist.adb.tcp.port 5555 2>/dev/null || true
            setprop service.adb.tcp.port 5555 2>/dev/null || true
            setprop persist.sys.usb.config adb 2>/dev/null || true
            start adbd 2>/dev/null || true
            sleep 0.8
          fi
          if ! is_usb_adb_ok || ! is_tcp_adb_listening; then
            setprop sys.usb.config none 2>/dev/null || true
            w=0
            while [ $w -lt 5 ]; do
              adbd_st=$(getprop init.svc.adbd | tr -d '\r\n')
              usb_st=$(getprop sys.usb.state | tr -d '\r\n')
              [ "$adbd_st" = "stopped" ] && [ "$usb_st" = "none" ] && break
              w=$((w+1))
              sleep 1
            done
            setprop persist.adb.tcp.port 5555 2>/dev/null || true
            setprop service.adb.tcp.port 5555 2>/dev/null || true
            setprop persist.sys.usb.config adb 2>/dev/null || true
            setprop sys.usb.config adb 2>/dev/null || true
            start adbd 2>/dev/null || true
          fi
        fi
      fi
      return 0
    fi
    [ -f /data/local/openstation/pause_usb_guard ] && return 0
    if ! is_usb_adb_ok; then
      sleep 2
      [ -f /data/local/openstation/pause_usb_guard ] && return 0
      if ! is_usb_adb_ok; then
        setprop persist.sys.usb.config adb 2>/dev/null || true
        setprop sys.usb.config none 2>/dev/null || true
        w=0
        while [ $w -lt 5 ]; do
          adbd_st=$(getprop init.svc.adbd | tr -d '\r\n')
          usb_st=$(getprop sys.usb.state | tr -d '\r\n')
          [ "$adbd_st" = "stopped" ] && [ "$usb_st" = "none" ] && break
          w=$((w+1))
          sleep 1
        done
        setprop persist.sys.usb.config adb 2>/dev/null || true
        setprop sys.usb.config adb 2>/dev/null || true
        start adbd 2>/dev/null || true
      fi
    fi
    return 0
  }

  apply_setting_if_needed() {
    ns="$1"
    key="$2"
    want="$3"
    cur=$(settings get "$ns" "$key" 2>/dev/null | tr -d '\r\n')
    if [ "$cur" != "$want" ]; then
      settings put "$ns" "$key" "$want" 2>/dev/null || true
    fi
  }

  repair_wireless_hardware() {
    chip="unknown"
    for sdev in /sys/bus/sdio/devices/*; do
      [ -r "$sdev/vendor" ] || continue
      sv=$(cat "$sdev/vendor" 2>/dev/null | tr -d '\r\n ')
      sd=$(cat "$sdev/device" 2>/dev/null | tr -d '\r\n ')
      case "$sv:$sd" in
        0x024c:0xa822|024c:a822) chip="realtek"; break ;;
        0x0000:0x0000|0000:0000) chip="unisoc"; break ;;
      esac
    done
    if [ "$chip" = "unknown" ]; then
      for vf in /sys/bus/pci/devices/*/vendor; do
        [ -r "$vf" ] || continue
        v=$(cat "$vf" 2>/dev/null | tr -d '\r\n ')
        case "$v" in
          0x8086|8086) chip="intel"; break ;;
        esac
      done
    fi
    if [ "$chip" = "unknown" ]; then
      for udev in /sys/bus/usb/devices/*; do
        [ -r "$udev/idVendor" ] || continue
        uv=$(cat "$udev/idVendor" 2>/dev/null | tr -d '\r\n ')
        up=$(cat "$udev/idProduct" 2>/dev/null | tr -d '\r\n ')
        case "$uv:$up" in
          8087:0a2a|0x8087:0x0a2a) chip="intel"; break ;;
        esac
      done
    fi

    case "$chip" in
      intel)
        bt_svc=$(getprop init.svc.btlinux-1.0 | tr -d '\r\n')
        vbt_svc=$(getprop init.svc.vendor.bluetooth-1-0 | tr -d '\r\n')
        if [ -d /sys/class/net/wlan0 ] && [ -e /sys/class/bluetooth/hci0 ] && [ "$bt_svc" = "running" ] && [ "$vbt_svc" != "running" ]; then
          return 0
        fi
        [ "$vbt_svc" = "running" ] && stop vendor.bluetooth-1-0 2>/dev/null || true
        for g in 482 493; do
          [ -d "/sys/class/gpio/gpio$g" ] || echo "$g" > /sys/class/gpio/export 2>/dev/null || true
          [ -w "/sys/class/gpio/gpio$g/direction" ] && echo high > "/sys/class/gpio/gpio$g/direction" 2>/dev/null || true
        done
        for mod in \
          /vendor/lib/modules/btintel.ko \
          /vendor/lib/modules/btusb.ko \
          /vendor/lib/backported_iwlwifi/compat.ko \
          /vendor/lib/backported_iwlwifi/cfg80211.ko \
          /vendor/lib/backported_iwlwifi/mac80211.ko \
          /vendor/lib/backported_iwlwifi/iwlwifi.ko \
          /vendor/lib/backported_iwlwifi/iwlmvm.ko; do
          mbase=$(basename "$mod" .ko)
          if [ -f "$mod" ] && ! grep -q "^${mbase} " /proc/modules 2>/dev/null; then
            insmod "$mod" 2>/dev/null || true
          fi
        done
        hw=0
        while [ $hw -lt 20 ] && { [ ! -e /sys/class/bluetooth/hci0 ] || [ ! -d /sys/class/net/wlan0 ]; }; do
          hw=$((hw+1))
          sleep 0.1
        done
        [ "$(getprop init.svc.vendor.bluetooth-1-0 | tr -d '\r\n')" = "running" ] && stop vendor.bluetooth-1-0 2>/dev/null || true
        if [ "$(getprop init.svc.btlinux-1.0 | tr -d '\r\n')" != "running" ]; then
          start btlinux-1.0 2>/dev/null || true
        fi
        ;;
      realtek)
        bt_svc=$(getprop init.svc.btlinux-1.0 | tr -d '\r\n')
        vbt_svc=$(getprop init.svc.vendor.bluetooth-1-0 | tr -d '\r\n')
        [ "$bt_svc" = "running" ] && stop btlinux-1.0 2>/dev/null || true
        [ -x /vendor/bin/wifi_power ] && /vendor/bin/wifi_power 1 >/dev/null 2>&1 || true
        for mod in /vendor/lib/modules/cfg80211.ko /vendor/lib/modules/mac80211.ko /vendor/lib/modules/88x2es.ko; do
          mbase=$(basename "$mod" .ko)
          [ -f "$mod" ] && ! grep -q "^${mbase} " /proc/modules 2>/dev/null && insmod "$mod" 2>/dev/null || true
        done
        [ -e /dev/ttyS1 ] && chown bluetooth:bluetooth /dev/ttyS1 2>/dev/null && chmod 0660 /dev/ttyS1 2>/dev/null || true
        if [ "$vbt_svc" != "running" ]; then
          start vendor.bluetooth-1-0 2>/dev/null || true
        fi
        ;;
      unisoc)
        bt_svc=$(getprop init.svc.btlinux-1.0 | tr -d '\r\n')
        vbt_svc=$(getprop init.svc.vendor.bluetooth-1-0 | tr -d '\r\n')
        [ "$bt_svc" = "running" ] && stop btlinux-1.0 2>/dev/null || true
        [ -x /vendor/bin/wifi_power ] && /vendor/bin/wifi_power 1 >/dev/null 2>&1 || true
        for mod in \
          /vendor/lib/modules/cfg80211.ko \
          /vendor/lib/modules/mac80211.ko \
          /vendor/lib/modules/uwe5621_bsp_sdio.ko \
          /vendor/lib/modules/sprdwl_ng.ko \
          /vendor/lib/modules/sprdbt_tty.ko; do
          mbase=$(basename "$mod" .ko)
          [ -f "$mod" ] && ! grep -q "^${mbase} " /proc/modules 2>/dev/null && insmod "$mod" 2>/dev/null || true
        done
        chown bluetooth:bluetooth /dev/ttyBT0 /dev/ttyBT1 /sys/class/rfkill/rfkill1/state /sys/class/rfkill/rfkill1/type /proc/bluetooth/sleep/btwrite 2>/dev/null || true
        if [ "$vbt_svc" != "running" ]; then
          start vendor.bluetooth-1-0 2>/dev/null || true
        fi
        ;;
    esac
  }

  repair_wireless_hardware
  prov_applied=0
  android_ready=0
  i=0
  while [ $i -lt 90 ]; do
    ensure_adb_props_and_gadget

    if settings get global adb_enabled >/dev/null 2>&1; then
      if [ "$prov_applied" -eq 0 ]; then
        apply_setting_if_needed global device_provisioned 1
        apply_setting_if_needed secure user_setup_complete 1
        apply_setting_if_needed global adb_enabled 1
        apply_setting_if_needed global development_settings_enabled 1
        apply_setting_if_needed secure install_non_market_apps 1
        apply_setting_if_needed global install_non_market_apps 1
        apply_setting_if_needed global stay_on_while_plugged_in 7
        apply_setting_if_needed global wifi_sleep_policy 2
        apply_setting_if_needed global hdmi_control_enabled 1
        if [ ! -f /data/local/openstation/.dns_seeded ]; then
          cur_m=$(settings get global private_dns_mode 2>/dev/null | tr -d '\r\n')
          case "$cur_m" in
            ""|"null"|"off"|"opportunistic")
              settings put global private_dns_mode hostname 2>/dev/null || true
              settings put global private_dns_specifier dns.comss.one 2>/dev/null || true
              ;;
          esac
          mkdir -p /data/local/openstation
          touch /data/local/openstation/.dns_seeded 2>/dev/null || true
        fi
        prov_applied=1
      fi

      bc=$(getprop sys.boot_completed | tr -d '\r\n')
      if [ "$bc" = "1" ] && pm path com.openstation.launcher >/dev/null 2>&1 && pm path com.openstation.ime >/dev/null 2>&1; then
        apply_setting_if_needed global adb_enabled 1
        apply_setting_if_needed global development_settings_enabled 1
        apply_setting_if_needed global device_provisioned 1
        apply_setting_if_needed secure user_setup_complete 1
        apply_setting_if_needed global stay_on_while_plugged_in 7
        apply_setting_if_needed global wifi_sleep_policy 2
        disable_wifi_power_save
        pm grant com.openstation.launcher android.permission.RECORD_AUDIO 2>/dev/null || true
        pm grant com.openstation.launcher android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true
        pm grant com.openstation.launcher android.permission.ACCESS_COARSE_LOCATION 2>/dev/null || true
        appops set com.openstation.launcher RECORD_AUDIO allow 2>/dev/null || true
        appops set com.openstation.launcher FINE_LOCATION allow 2>/dev/null || true
        appops set com.openstation.launcher COARSE_LOCATION allow 2>/dev/null || true
        appops set com.openstation.launcher SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
        ime enable com.openstation.ime/.OpenStationImeService 2>/dev/null || true
        cur_ime=$(settings get secure default_input_method 2>/dev/null | tr -d '\r\n')
        if [ ! -f /data/local/openstation/.rom_boot_configured ] || [ -z "$cur_ime" ] || [ "$cur_ime" = "null" ]; then
          ime set com.openstation.ime/.OpenStationImeService 2>/dev/null || true
        fi
        cur_home=$(pm resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN 2>/dev/null | tr -d '\r\n')
        case "$cur_home" in
          *com.openstation.launcher*) ;;
          *)
            cmd package set-home-activity com.openstation.launcher/.MainActivity 2>/dev/null || pm set-home-activity com.openstation.launcher/.MainActivity 2>/dev/null || true
            am start -a android.intent.action.MAIN -c android.intent.category.HOME -n com.openstation.launcher/.MainActivity 2>/dev/null || true
            ;;
        esac
        touch /data/local/openstation/.rom_boot_configured 2>/dev/null || true
        sleep 2
        ensure_adb_props_and_gadget
        android_ready=1
        break
      fi
    fi

    i=$((i+1))
    sleep 2
  done

  while true; do
    ensure_adb_props_and_gadget
    sleep 10
  done
) </dev/null >/dev/null 2>&1 &
# --- OPENSTATION DAEMON END ---
