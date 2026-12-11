// نقطة التشغيل المحلية (في الساندبوكس / جهازك). للنشر على Vercel استخدم
// api/index.js اللي بيصدّر نفس التطبيق كـ Serverless Function.
"use strict";

const app = require("./lib/app");

const PORT = process.env.PORT || 8787;

app.listen(PORT, "0.0.0.0", () => {
  console.log(`Wesal X O listening on http://0.0.0.0:${PORT}`);
});
