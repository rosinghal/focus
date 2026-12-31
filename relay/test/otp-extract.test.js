'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { extractOtp } = require('../lib/otp-extract');

test('codes are found in common messages', () => {
  assert.equal(extractOtp('Your OTP is 482913. Do not share it with anyone.')?.code, '482913');
  assert.equal(extractOtp('482913 is your verification code')?.code, '482913');
  assert.equal(extractOtp('Your OTP for the purchase of Rs 1500 on card 4321 is 837261')?.code, '837261');
  assert.equal(extractOtp('482913 is your Facebook code')?.code, '482913');
  assert.equal(extractOtp('Your OTP no: 482913')?.code, '482913');
  assert.equal(extractOtp('Your code is 12345678')?.code, '12345678');
  assert.equal(extractOtp('Use this code to log in to your account: 482913')?.code, '482913');
  assert.equal(extractOtp('Your OTP no: 48291')?.code, '48291');
  assert.equal(extractOtp('One-time password for your account: 482913')?.code, '482913');
});

test('a reference or order number does not beat the code', () => {
  assert.equal(extractOtp('482913 is your OTP. Ref no: 998877')?.code, '482913');
  assert.equal(extractOtp('482913 is your OTP, ref no: 998877')?.code, '482913');
  assert.equal(extractOtp('482-913 is your OTP, ref no: 998877')?.code, '482913');
  assert.equal(extractOtp('Your OTP to log in: 4821, ref no: 998877')?.code, '4821');
  assert.equal(extractOtp('Your OTP is 4821 (ref: 998877)')?.code, '4821');
  assert.equal(extractOtp('Card 482913 is active, your code is 4821')?.code, '4821');
  assert.equal(extractOtp('Your OTP is 4821. Order ID: 482913')?.code, '4821');
});

test('an amount or card number does not hide the code', () => {
  assert.equal(extractOtp('OTP for payment of Rs 5000 from your account: 482913')?.code, '482913');
  assert.equal(extractOtp('Your code 482913 USD 50.00 at Shop')?.code, '482913');
  assert.equal(extractOtp('Your code is 482913\nRs 500 at Amazon')?.code, '482913');
  assert.equal(extractOtp('Payment of 5000 INR. 4821 is your OTP')?.code, '4821');
  assert.equal(extractOtp('Paid 5000 INR - 4821 is your OTP')?.code, '4821');
  assert.equal(extractOtp('Pay 5000 rupees. 4821 is your OTP')?.code, '4821');
  assert.equal(extractOtp('OTP to pay 5000 rupees from your account: 482913')?.code, '482913');
  assert.equal(extractOtp('OTP for card ending 4321 on your account: 482913')?.code, '482913');
  assert.equal(extractOtp('OTP to authorise Rs 12000 with your credit card: 482913')?.code, '482913');
});

test('a helpline number does not beat the code', () => {
  assert.equal(extractOtp('123456 is your OTP. Not you? Call 1800 2098')?.code, '123456');
  assert.equal(extractOtp('OTP is 4821. Not you? Call 180026 now')?.code, '4821');
});

test('messages without a code are left alone', () => {
  assert.equal(extractOtp('Never share your OTP with anyone.')?.code, undefined);
  assert.equal(extractOtp('Rs 2500 was debited from account 1234')?.code, undefined);
  assert.equal(extractOtp('Use code SAVE20 at checkout for 20% off')?.code, undefined);
  assert.equal(extractOtp('Deliver to PIN code 560001')?.code, undefined);
  assert.equal(extractOtp('Deliver to PIN code - 560001')?.code, undefined);
  assert.equal(extractOtp('Order ID: 482913. Show the QR code at the counter')?.code, undefined);
  assert.equal(extractOtp('Order 482913 is ready, show QR code at the counter')?.code, undefined);
  assert.equal(extractOtp('See you at 6')?.code, undefined);
});
