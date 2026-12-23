# -*- coding: utf-8 -*-
"""
AsafNuvio (phone and iPhone): our name and our Hebrew over the base project's texts. Safe to run again; run after every
merge (the build runs it too).

1. Texts where "Nuvio" means this app say "AsafNuvio" (English and Hebrew). Texts about the Nuvio account, library, sync,
   supporters or watch parties keep "Nuvio": those really are Nuvio's.
2. values-iw/values-he/asafnuvio_texts.xml hold our Hebrew for texts that came without it. Once the base project ships a
   text's Hebrew, ours goes (the same name twice does not build).
"""
import glob
import os
import re

RES = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'composeApp', 'src', 'commonMain', 'composeResources')
APP_NAME = set('''
addons_empty_subtitle addons_tracking_consent_body collections_editor_tmdb_title_helper app_brand_name
settings_licenses_attributions_tmdb_body settings_licenses_attributions_imdb_body settings_licenses_attributions_trakt_body
settings_licenses_attributions_simkl_body settings_licenses_attributions_premiumize_body settings_licenses_attributions_torbox_body
settings_licenses_attributions_mdblist_body settings_licenses_attributions_introdb_body
settings_appearance_app_icon_android_confirmation_message settings_notifications_disabled_in_app
settings_notifications_permission_disabled settings_trakt_auth_method_description settings_trakt_auth_method_browser_description
settings_trakt_device_approval_redirect settings_trakt_disconnect_description settings_simkl_sync_info_description
settings_simkl_sync_info_manual tracking_watch_progress_dialog_subtitle trakt_library_source_subtitle
trakt_library_source_dialog_subtitle details_servers_unreachable updates_message_allow_installs trakt_device_activation_instruction
whats_new_load_failed profile_biometric_disable_failed profile_pin_clear_cleanup_failed settings_advanced_dns_note
downloads_storage_app settings_anilist_approval_description discord_rpc_login_description
discord_rpc_show_title_as_name_description downloads_background_mode_description player_picture_in_picture
plex_sign_in_subtitle p2p_consent_body settings_wetrakr_approval_description
'''.split())
TEXT = re.compile(r'(<string name="([^"]+)"[^>]*>)(.*?)(</string>)', re.S)

changed = 0
for d in ('values', 'values-iw', 'values-he'):
    for f in glob.glob(os.path.join(RES, d, '*.xml')):
        s = open(f, encoding='utf-8', newline='').read()
        out = TEXT.sub(lambda m: m.group(0) if m.group(2) not in APP_NAME else
                       m.group(1) + re.sub(r'(?<![A-Za-z])Nuvio(?![A-Za-z]| Sync)', 'AsafNuvio', m.group(3)) + m.group(4), s)
        if out != s:
            open(f, 'w', encoding='utf-8', newline='').write(out)
            changed += 1
print(f'{changed} files renamed')

for d in ('values-iw', 'values-he'):
    ours = os.path.join(RES, d, 'asafnuvio_texts.xml')
    if not os.path.exists(ours):
        continue
    names = set()
    for f in glob.glob(os.path.join(RES, d, '*.xml')):
        if os.path.basename(f) != 'asafnuvio_texts.xml':
            names |= {m.group(2) for m in TEXT.finditer(open(f, encoding='utf-8').read())}
    base = set()
    for f in glob.glob(os.path.join(RES, 'values', '*.xml')):
        base |= {m.group(2) for m in TEXT.finditer(open(f, encoding='utf-8').read())}
    s = open(ours, encoding='utf-8').read()
    kept = re.sub(r' *<string name="([^"]+)"[^>]*>.*?</string>\n', lambda m: '' if m.group(1) in names or m.group(1) not in base else m.group(0), s, flags=re.S)
    if kept != s:
        open(ours, 'w', encoding='utf-8', newline='').write(kept)
    print(f'{d}: {s.count("<string ") - kept.count("<string ")} of our Hebrew texts dropped (the base project has its own, or dropped the text)')
