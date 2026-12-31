'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { extractOtp } = require('../lib/otp-extract');

test('codes are found in common messages', () => {
  assert.equal(extractOtp('Your OTP is 482913. Do not share it with anyone.')?.code, '482913');
  assert.equal(extractOtp('482913 is your verification code')?.code, '482913');
  assert.equal(extractOtp('Your OTP for the purchase of Rs 1500 on card 4321 is 837261')?.code, '837261');
});

test('messages without a code are left alone', () => {
  assert.equal(extractOtp('Never share your OTP with anyone.')?.code, undefined);
  assert.equal(extractOtp('Rs 2500 was debited from account 1234')?.code, undefined);
  assert.equal(extractOtp('See you at 6')?.code, undefined);
});
