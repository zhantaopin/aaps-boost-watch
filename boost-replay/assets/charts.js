// 静态总览图：血糖 + IOB + SMB 事件 + 停针区
(function () {
  var style = getComputedStyle(document.documentElement);
  var v = function (n) { return style.getPropertyValue(n).trim(); };
  var ink = v('--ink'), muted = v('--muted'), rule = v('--rule'), bg2 = v('--bg2');
  var gluc = v('--glucose'), iob = v('--iob'), acc2 = v('--accent2'), sus = v('--suspend');

  var chart = echarts.init(document.getElementById('chart-overview'), null, { renderer: 'svg' });

  var mins = function (h, m) { return h * 60 + m; };
  var T0 = mins(16, 30);
  var fmtT = function (val) {
    var m = Math.round(val);
    var hh = Math.floor(m / 60), mm = m % 60;
    return hh + ':' + ('0' + mm).slice(-2);
  };

  var bg = [[1631,10.4],[1636,10.9],[1640,11.4],[1645,11.8],[1650,12.1],[1700,12.2],[1705,11.3],[1710,10.8],[1715,10.1],[1720,9.2],[1725,8.0],[1730,7.1],[1735,6.0],[1740,5.4],[1745,5.1],[1750,5.3],[1755,5.6],[1800,6.0],[1805,6.6],[1810,6.6],[1815,7.0],[1820,7.1],[1825,7.2],[1835,7.3],[1840,7.2],[1845,7.0],[1850,6.9],[1855,6.6],[1900,6.4],[1905,6.2],[1910,6.3],[1920,6.2],[1925,6.3],[1931,6.4],[1935,6.5],[1940,6.6],[1945,7.0],[1950,7.4],[1955,7.6],[2000,7.8],[2005,7.9],[2010,7.9],[2015,7.9],[2020,8.2],[2025,8.2],[2030,8.3]].map(function (p) { return [mins(Math.floor(p[0]/100), p[0]%100), p[1]]; });

  var iobEst = [[1630,0.3],[1640,0.9],[1650,1.5],[1700,2.0],[1710,2.3],[1725,2.4],[1745,2.2],[1805,1.52]].map(function (p) { return [mins(Math.floor(p[0]/100), p[0]%100), p[1]]; });
  var iobReal = [[1805,1.52],[1825,1.30],[1855,0.64],[1900,0.48],[1905,0.41],[1910,0.33],[1920,0.22],[1931,0.16],[1935,0.18],[1940,0.20],[1950,0.57],[2000,0.83],[2010,0.72],[2015,0.75],[2020,0.69],[2025,0.71],[2030,0.73]].map(function (p) { return [mins(Math.floor(p[0]/100), p[0]%100), p[1]]; });

  var bolus = [[1631,0.5],[1636,0.6],[1640,0.6],[1645,0.2],[1650,0.2],[1700,0.4],[1940,0.1],[1945,0.2],[1950,0.2]].map(function (p) { return [mins(Math.floor(p[0]/100), p[0]%100), p[1]]; });

  chart.setOption({
    animation: false,
    backgroundColor: 'transparent',
    legend: { top: 0, textStyle: { color: muted, fontSize: 12 }, data: ['血糖', 'IOB（虚线=估读）', 'SMB'] },
    grid: { left: 46, right: 46, top: 34, bottom: 28 },
    tooltip: { trigger: 'axis', appendToBody: true, backgroundColor: bg2, borderColor: rule, textStyle: { color: ink } },
    xAxis: {
      type: 'value', min: mins(16,30), max: mins(20,35), interval: 30,
      axisLabel: { color: muted, formatter: fmtT, fontSize: 11 },
      axisLine: { lineStyle: { color: rule } }, splitLine: { show: false }
    },
    yAxis: [
      { type: 'value', min: 3.2, max: 13.2, name: 'mmol/L', nameTextStyle: { color: muted },
        axisLabel: { color: muted }, splitLine: { lineStyle: { color: rule, opacity: .6 } } },
      { type: 'value', min: 0, max: 2.8, name: 'IOB U', nameTextStyle: { color: iob },
        axisLabel: { color: iob }, splitLine: { show: false } }
    ],
    series: [
      {
        name: '血糖', type: 'line', data: bg, yAxisIndex: 0,
        lineStyle: { color: gluc, width: 2.6 }, itemStyle: { color: gluc }, symbol: 'none',
        areaStyle: { color: gluc, opacity: .07 },
        markLine: {
          silent: true, symbol: 'none',
          data: [
            { yAxis: 6.7, lineStyle: { color: muted, type: 'dashed' }, label: { formatter: '目标 6.7', color: muted, position: 'insideEndTop', fontSize: 10 } },
            { yAxis: 3.6, lineStyle: { color: sus, type: 'dashed' }, label: { formatter: '停针 3.6', color: sus, position: 'insideEndTop', fontSize: 10 } }
          ]
        },
        markArea: {
          silent: true,
          itemStyle: { color: sus, opacity: .12 },
          label: { color: sus, fontSize: 11, fontWeight: 700 },
          data: [[{ name: '停针 90 min', xAxis: mins(17,25) }, { xAxis: mins(18,55) }]]
        }
      },
      { name: 'IOB（虚线=估读）', type: 'line', data: iobEst, yAxisIndex: 1, lineStyle: { color: iob, width: 1.6, type: 'dashed', opacity: .6 }, itemStyle: { color: iob }, symbol: 'none' },
      { name: 'IOB', type: 'line', data: iobReal, yAxisIndex: 1, lineStyle: { color: iob, width: 2 }, itemStyle: { color: iob }, symbol: 'none', tooltip: { show: false } },
      {
        name: 'SMB', type: 'bar', data: bolus, yAxisIndex: 1, barWidth: 7,
        itemStyle: { color: acc2, borderRadius: 3 },
        label: { show: true, position: 'top', color: acc2, fontSize: 10, formatter: function (p) { return p.value[1] + 'U'; } }
      }
    ]
  });
  window.addEventListener('resize', function () { chart.resize(); });
})();
