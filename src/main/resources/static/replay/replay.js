const byId = id => document.getElementById(id);
const signed = value => (value > 0 ? "+" : "") + value.toFixed(2);
const pct = bp => signed(bp / 100) + "%";
const won = value => value.toLocaleString("ko-KR") + "원";
let selected = 0;
let offset = minutes.indexOf(30);

function drawChart(item) {
    const data = minutes.map((_, i) => measure(item, i));
    const values = data.flatMap(d => [d.stock, d.benchmark]);
    const low = Math.floor(Math.min(...values) / 100) * 100 - 50;
    const high = Math.ceil(Math.max(...values) / 100) * 100 + 50;
    const x = i => 52 + minutes[i] * 9;
    const y = bp => 12 + (high - bp) * 178 / (high - low);
    const line = key => data.map((d, i) => x(i) + "," + y(d[key])).join(" ");
    const ticks = [];
    for (let bp = low + 50; bp < high; bp += 100) {
        ticks.push(`<path d="M46 ${y(bp)}H600" stroke="#dae3ef"/>
            <text x="36" y="${y(bp)+5}" text-anchor="end">${bp/100}%</text>`);
    }
    byId("plot").innerHTML = `<svg viewBox="0 0 610 222" aria-hidden="true">
        <defs><linearGradient id="wash" x2="0" y2="1"><stop stop-color="#2470eb" stop-opacity=".19"/>
        <stop offset="1" stop-color="#2470eb" stop-opacity=".01"/></linearGradient></defs>
        ${ticks.join("")}
        <polygon points="52,190 ${line("stock")} 592,190" fill="url(#wash)"/>
        <polyline points="${line("benchmark")}" stroke="#078273" stroke-dasharray="6 5"/>
        <polyline points="${line("stock")}" stroke="#2463dd"/>
        <path d="M${x(offset)} 6V190" stroke="#60738f" stroke-dasharray="3 4"/>
        ${minutes.map((m,i) => `<circle cx="${x(i)}" cy="${y(data[i].stock)}" r="${i===offset?7:4.5}" fill="#2463dd"/>
            <text x="${x(i)}" y="212" text-anchor="middle">${m}분</text>`).join("")}
        <circle cx="${x(offset)}" cy="${y(data[offset].benchmark)}" r="5" fill="#078273"/>
    </svg>`;
}

function render() {
    const item = scenarios[selected];
    const { score, change, rules, bonus } = explain(item);
    const { stock, benchmark, excess, followed } = measure(item, offset);
    byId("stock").textContent = item.name + " · 가격 경로";
    byId("metrics").innerHTML = `
        <div>종목 변동률<b>${pct(stock)}</b></div>
        <div>시장 중앙값<b>${pct(benchmark)}</b></div>
        <div>시장 대비<b>${signed(excess/100)}%p</b></div>`;
    drawChart(item);
    byId("score").innerHTML = `<strong>${score}</strong> / 100
        <span>${score >= 60 ? "높음" : score >= 30 ? "보통" : "낮음"}</span>
        <p>평균가 ${won(item.mean)} → ${won(item.prices[0])} (${signed(change)}%)<br>
        1분 거래량은 직전 평균의 ${item.volumeRatio}배</p>`;
    byId("rules").innerHTML = rules.map(rule => `
        <div class="row"><div>${rule.name}<small>${rule.detail}</small></div>
        <b>${rule.points ? "+" + rule.points : "미충족"}</b></div>`).join("") +
        `<div class="row">복수 규칙 보너스<b>+${bonus}</b></div>`;
    const title = followed === null ? "방향 판단 보류" : followed ? "시장 대비 방향 지속" : "시장 대비 방향 반전";
    byId("verdict").textContent = offset ? minutes[offset] + "분 후 · " + title : "탐지 시점 · " + won(item.prices[0]);
    byId("reason").textContent = offset
        ? `종목 변동률 ${pct(stock)}에서 시장 중앙값 ${pct(benchmark)}을 빼면 ${signed(excess/100)}%p입니다. ` +
          (followed === null ? "시장과 같은 폭으로 움직였습니다." :
          `탐지 당시 ${change > 0 ? "상승" : "하락"} 방향과 ${followed ? "같습니다." : "반대입니다."}`)
        : "이 가격을 기준으로 이후 변동률을 계산합니다. 원하는 측정 시점을 선택해 보세요.";
    for (const [id, active] of [["cases", selected], ["times", offset]]) {
        Array.from(byId(id).children).forEach((button, i) => button.setAttribute("aria-pressed", String(active === i)));
    }
}

function choices(id, labels, select) {
    labels.forEach((label, i) => {
        const button = document.createElement("button");
        button.innerHTML = label;
        button.addEventListener("click", () => { select(i); render(); });
        byId(id).append(button);
    });
}
choices("cases", scenarios.map((item,i) => `<span>0${i+1}</span><b>${item.name}<small>${item.label}</small></b>`),
    i => { selected = i; });
choices("times", minutes.map(m => m ? m + "분 후" : "탐지"), i => { offset = i; });
render();
