// Vercel function: POST /api/<callableName>. Logic lives in src/vercel.ts (built to lib/).
module.exports = require('../lib/src/vercel.js').callable;
