// The relay keeps its own tests next to its code; this brings them into `npm test`.
require('../relay/test/launcher.test');
require('../relay/test/mailboxes.test');
require('../relay/test/otp-extract.test');
require('../relay/test/seal.test');
require('../relay/test/server.test');
