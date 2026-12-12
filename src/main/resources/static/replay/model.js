// Standalone, offline examples. Each path starts at detection. Market values are basis points.
const scenarios = [
    { name: "한빛모빌리티", label: "가격·거래량 급등", mean: 25000, volumeRatio: 4.8,
      prices: [26000, 26130, 26052, 26520, 26780], market: [0, 10, 30, 50, 35] },
    { name: "세림소재", label: "가격 급락", mean: 50000, volumeRatio: 1.6,
      prices: [48000, 47520, 47760, 48480, 48960], market: [0, -20, -35, -25, 10] },
    { name: "누리시스템", label: "가격 급등", mean: 10000, volumeRatio: 2.1,
      prices: [10400, 10452, 10504, 10556, 10608], market: [0, 35, 120, 225, 250] }
];
const minutes = [0, 5, 15, 30, 60];

// Illustrate the three price/volume rules for complete synthetic inputs only.
function explain({ mean, prices, volumeRatio }) {
    const change = (prices[0] - mean) * 100 / mean;
    const price = Math.abs(change) >= 3;
    const volume = volumeRatio >= 3;
    const rules = [
        { name: "가격 급변", detail: "직전 평균 대비 ±3% 이상", points: price ? 25 : 0 },
        { name: "거래량 급증", detail: "1분 거래량이 평균의 3배 이상", points: volume ? 25 : 0 },
        { name: "가격·거래량 동시 급변", detail: "두 조건을 동시에 충족", points: price && volume ? 35 : 0 }
    ];
    const bonus = rules.filter(rule => rule.points).length >= 2 ? 10 : 0;
    const score = Math.min(100, rules.reduce((sum, rule) => sum + rule.points, bonus));
    return { change, rules, bonus, score };
}

function measure({ mean, prices, market }, index) {
    // Fixture returns are exact multiples of one basis point.
    const stock = Math.round((prices[index] - prices[0]) * 10000 / prices[0]);
    const excess = stock - market[index];
    const direction = Math.sign(prices[0] - mean);
    const followed = direction && excess ? Math.sign(excess) === direction : null;
    return { stock, benchmark: market[index], excess, followed };
}

if (typeof module !== "undefined") module.exports = { scenarios, minutes, explain, measure };
