# Wesal avatar picker

## Source and integration decision

The Made Good Designs Avatar Maker page describes a standalone browser tool and documents no embed SDK, app API, or callback mechanism for handing its generated image to a native app. Wesal therefore does not scrape the page, inject JavaScript into it, or merely open it in a WebView. Instead, the in-app catalog uses DiceBear's documented HTTP API, the open-source avatar library identified by the Made Good Designs page. The shipped picker uses only styles the page lists as CC0: Lorelei, Notionists, Open Peeps, Pixel Art, Thumbs, and Shapes. No attribution is required for those styles.

References:
- Made Good Designs: https://madegooddesigns.com/tools/avatar-maker/
- DiceBear HTTP API docs: https://www.dicebear.com/integrations/http-api/

## Data flow

1. The native picker requests six random previews using random UUID seeds; it sends no Wesal account ID, phone number, or personal photo.
2. The user selects a preview, can request a different set, then confirms or cancels.
3. Confirmed PNG bytes are decoded/downscaled into the app-private `filesDir/profile_photo.jpg`; this remains locally available for the same account.
4. The app sends the compact image payload and the validated DiceBear source URL to `wesal_set_avatar`. The server checks the account token, validates the URL against the shipped CC0 style allowlist, stores the image payload and URL in `wesal_users.avatar_b64` and `avatar_url`, and bumps `avatar_ver`.
5. Other clients continue to render the persisted image bytes, not a live third-party URL, and the profile cache is versioned. If server sync fails, the app keeps the local image and explicitly reports that it did not sync.

The existing account welcome sheet opens this picker after a new registration and retains Skip. Settings → My Account → My Profile Picture opens the same picker. A missing network/API response leaves the user's current/default avatar unchanged and offers retry. Existing profile image viewing and chat/status image selection are distinct and remain available.

## Removed status-editor controls

At the user's request, the collage and crop/trim controls and their status-specific implementation were removed. The gallery/camera path for publishing a single photo or video status remains, as the user clarified. This removes code and controls, not any already-published statuses or their persisted data. Cropping/trimming used by the chat attachment flow remains untouched.

## Verification limits

CI unit tests cover style URL allowlisting; a live test checks the documented API returns a PNG. Live Supabase smoke tests verify the authenticated `set_avatar`/`get_avatars` flow persists both image bytes and its source URL and rejects a URL outside the allowlist. Build/emulator smoke tests verify APK installation and launch, but do not automate taps through the picker UI on a physical handset.
