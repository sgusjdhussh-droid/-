# Hamama API — deployable build

This directory is the Vercel deployment of the backend in `../server`. It is
generated, not hand-written, so it must be regenerated whenever the server
changes:

```bash
cd server
npx esbuild src/runtime.ts src/config.ts \
  --bundle --platform=node --target=node20 --format=cjs \
  --packages=external --minify --outdir=.vbuild3
cp .vbuild3/runtime.js ../deploy/lib/runtime.js
cp .vbuild3/config.js  ../deploy/lib/config.js
```

`--packages=external` keeps `pg` and `ws` out of the bundle; Vercel installs
them from `package.json`, which is why there is no build step here at all.

`api/index.js` exports a synchronously-created `http.Server` that forwards
requests and `upgrade` events into the runtime from `../server/src/runtime.ts`.
Vercel drives connections into that export, which is how the WebSocket path is
reached without the platform needing to understand it.
