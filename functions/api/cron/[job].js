// Vercel function: GET /api/cron/<job>, protected by CRON_SECRET.
module.exports = require('../../lib/src/vercel.js').cron;
