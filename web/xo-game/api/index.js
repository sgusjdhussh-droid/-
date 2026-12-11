// نقطة الدخول على Vercel: Serverless Function واحدة بتخدم كل /api/* عن طريق
// نفس تطبيق Express (lib/app.js).
module.exports = require("../lib/app");
