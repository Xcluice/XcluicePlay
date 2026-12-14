#!/usr/bin/env python3
"""Enhance MainActivity.kt download/update labels to display Smart Update progress & data savings."""
from pathlib import Path
import sys

target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/java/com/xcluice/play/MainActivity.kt")
src = target.read_text(encoding="utf-8")

replacements = [
    (
        '''        val text = "${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)}"''',
        '''        val text = if (state.isSmartUpdate && state.savedPercent > 0) {
            "Smart Update · ${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)} (saved ${state.savedPercent}%)"
        } else {
            "${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)}"
        }'''
    ),
    (
        '''            DownloadPhase.PENDING -> "Connecting..."
            DownloadPhase.DOWNLOADING -> "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"''',
        '''            DownloadPhase.PENDING -> dlState.statusDetail ?: "Connecting..."
            DownloadPhase.DOWNLOADING -> if (dlState.isSmartUpdate && dlState.savedPercent > 0) {
                "Smart Update · ${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)} (saved ${dlState.savedPercent}%)"
            } else {
                "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"
            }'''
    ),
    (
        '''                    DownloadPhase.PENDING -> "Connecting..."
                    DownloadPhase.DOWNLOADING -> "Downloading ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"''',
        '''                    DownloadPhase.PENDING -> dlState.statusDetail ?: "Connecting..."
                    DownloadPhase.DOWNLOADING -> if (dlState.isSmartUpdate && dlState.savedPercent > 0) {
                        "Smart Update ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)} · saved ${dlState.savedPercent}%) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    } else {
                        "Downloading ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    }'''
    ),
]

changed = 0
for old, new in replacements:
    if old in src:
        src = src.replace(old, new, 1)
        changed += 1

target.write_text(src, encoding="utf-8")
print(f"patch_smart_update_ui: applied {changed}/{len(replacements)} UI patches")
