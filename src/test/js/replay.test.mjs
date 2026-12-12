import assert from "node:assert/strict";
import test from "node:test";
import model from "../../main/resources/static/replay/model.js";

const { scenarios, minutes, measure, explain } = model;

test("replay includes both threshold boundaries and awards the bonus once", () => {
    const score = (price, volumeRatio) => explain({ mean: 10000, prices: [price], volumeRatio }).score;
    assert.equal(score(10299, 2.99), 0);
    assert.equal(score(10300, 2.99), 25);
    assert.equal(score(9701, 3), 25);
    assert.equal(score(9700, 3), 95);
    assert.equal(score(10300, 3), 95);
});

test("replay fixtures match every horizon and have exact basis-point returns", () => {
    for (const item of scenarios) {
        assert.equal(item.prices.length, minutes.length);
        assert.equal(item.market.length, minutes.length);
        assert.equal(measure(item, 0).followed, null);
        for (const [index, price] of item.prices.entries()) {
            assert.equal((price - item.prices[0]) * 10000 % item.prices[0] === 0, true);
            assert.ok(Number.isFinite(measure(item, index).excess));
        }
    }
});

test("market adjustment can reverse an upward move and ties stay undecided", () => {
    const at = minutes.indexOf(30);
    assert.deepEqual(scenarios.map(item => measure(item, at).followed), [true, false, false]);
    assert.equal(measure(scenarios[1], minutes.indexOf(5)).followed, true);
    assert.deepEqual(measure(scenarios[2], at), { stock: 150, benchmark: 225, excess: -75, followed: false });
    assert.equal(measure({ ...scenarios[2], market: [0, 50] }, 1).followed, null);
});
