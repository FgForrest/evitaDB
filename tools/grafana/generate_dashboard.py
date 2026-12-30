#!/usr/bin/env python3
"""
Generates the evitaDB Grafana dashboard (`docker/observability/grafana/dashboards/evitadb.json`).

The dashboard is generated rather than edited by hand because it has ~200 panels whose PromQL shares the same
selectors, aggregation rules and styling. Edit this script, run it and commit both files:

    python3 tools/grafana/generate_dashboard.py

Conventions the generated queries follow (see the "Grafana dashboard" section of
`documentation/user/en/operate/observe.md`):

- every selector is built from the hidden constant variables `group_label` (label that identifies one evitaDB
  deployment, `job` in a plain Prometheus setup) and `instance_label` (label that identifies one server process /
  pod, `instance` in a plain Prometheus setup), so the dashboard works with any scrape / relabeling configuration,
- counters are always aggregated with `sum(rate(...))` / `sum(increase(...))`, so the values survive restarts and
  `All` instances show the whole history of a deployment,
- gauges that describe the shared catalog data (sizes, record counts) use `max` across instances, gauges that
  describe resources of a process (memory, sessions, CPU) use `sum`,
- metrics a particular evitaDB version does not publish simply leave their panel empty with an explanatory note.
"""

import json
import os
import re
import sys

DS = {'type': 'prometheus', 'uid': '${datasource}'}
IL = '${instance_label}'
GL = '${group_label}'
TOKENS = {
    '{FCN}': GL + '="$group", ' + IL + '=~"$instance", catalogName=~"$catalogName|N/A", catalogName!~".+_[0-9]{13}"',
    '{FC}': GL + '="$group", ' + IL + '=~"$instance", catalogName=~"$catalogName", catalogName!~".+_[0-9]{13}"',
    '{FE}': GL + '="$group", ' + IL + '=~"$instance", catalogName=~"$catalogName", catalogName!~".+_[0-9]{13}", '
        'name=~"$entityType"',
    '{FQ}': GL + '="$group", ' + IL + '=~"$instance", catalogName=~"$catalogName", catalogName!~".+_[0-9]{13}", '
        'entityType=~"$entityType"',
    '{F}': GL + '="$group", ' + IL + '=~"$instance"',
    '{RI}': '[$__rate_interval]',
    '{RG}': '[$__range]',
    '{IL}': IL,
}


def E(expr):
    """Expands the selector / range tokens in a PromQL template (plain replace, so PromQL braces stay literal)."""
    for k, v in TOKENS.items():
        expr = expr.replace(k, v)
    return expr


def T(expr, legend='__auto', **kw):
    """Creates a target description."""
    return dict(expr=E(expr), legend=legend, **kw)


def thr(*steps):
    """Creates absolute thresholds; the first step is the base color."""
    return {'mode': 'absolute', 'steps': [{'color': s[0], 'value': s[1] if len(s) > 1 else None} for s in steps]}


def targets(ts, instant=False):
    """Converts target descriptions to Grafana Prometheus targets."""
    out = []
    for i, t in enumerate(ts):
        inst = t.get('instant', instant)
        x = {'datasource': DS, 'editorMode': 'code', 'expr': t['expr'], 'legendFormat': t['legend'],
            'range': not inst, 'instant': inst, 'refId': chr(65 + i)}
        if t.get('format'):
            x['format'] = t['format']
        out.append(x)
    return out


def by_re(regex, props):
    return {'matcher': {'id': 'byRegexp', 'options': regex}, 'properties': props}


def ov_color(regex, color):
    return by_re(regex, [{'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': color}}])


def ov_dash(regex, color=None):
    props = [{'id': 'custom.lineStyle', 'value': {'fill': 'dash', 'dash': [10, 10]}},
        {'id': 'custom.fillOpacity', 'value': 0}]
    if color:
        props.append({'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': color}})
    return by_re(regex, props)


def ov_right(regex, unit=None):
    props = [{'id': 'custom.axisPlacement', 'value': 'right'}]
    if unit:
        props.append({'id': 'unit', 'value': unit})
    props.append({'id': 'custom.fillOpacity', 'value': 0})
    return by_re(regex, props)


def ov_thr(regex, t):
    return by_re(regex, [{'id': 'color', 'value': {'mode': 'thresholds'}}, {'id': 'thresholds', 'value': t}])


def value_map(mapping):
    """Creates a value mapping from {value: (color, text)}."""
    return [{'type': 'value', 'options': {str(k): {'color': c, 'index': i, 'text': txt}
        for i, (k, (c, txt)) in enumerate(mapping.items())}}]


OK_MAP = lambda ok, bad: value_map({0: ('dark-green', ok), 1: ('dark-red', bad)})


def base(kind, o, tgts):
    p = {'type': kind, 'title': o['title'], 'description': o.get('desc', ''), 'datasource': DS,
        'w': o['w'], 'h': o['h'], 'targets': tgts}
    if o.get('interval'):
        p['interval'] = o['interval']
    if o.get('maxDataPoints'):
        p['maxDataPoints'] = o['maxDataPoints']
    return p


def stat(**o):
    instant = o.get('instant', False)
    color = o.get('color', 'dark-blue')
    p = base('stat', o, targets(o['t'], instant))
    defaults = {'color': {'mode': 'thresholds'} if o.get('thresholds') else {'mode': 'fixed', 'fixedColor': color},
        'unit': o.get('unit', 'short'), 'noValue': o.get('noValue', '—'), 'mappings': o.get('mappings', []),
        'thresholds': o.get('thresholds', thr((color,)))}
    if 'decimals' in o:
        defaults['decimals'] = o['decimals']
    p['fieldConfig'] = {'defaults': defaults, 'overrides': o.get('overrides', [])}
    p['options'] = {'colorMode': 'background', 'graphMode': 'none' if (o.get('graph') is False or instant) else 'area',
        'justifyMode': 'auto', 'orientation': 'auto',
        'reduceOptions': {'calcs': [o.get('calc', 'lastNotNull')], 'fields': '', 'values': False},
        'textMode': o.get('textMode', 'auto'), 'wideLayout': True, 'showPercentChange': False}
    return p


RED_COLORS = ('red', 'dark-red', 'semi-dark-red', 'light-red', 'super-light-red')


def hide_zero_series(o, tgts):
    """
    Drops the zero samples of the series that would paint a non-existent problem. In a stacked chart a series that is
    constantly zero still draws its line on top of the stack, so a red `ERROR` series at zero outlines the whole chart
    in red even though there is no error at all; without the zero samples a series appears only where it has a value.
    Unstacked charts get the same treatment for the targets highlighted in red (e.g. `Rejected`), which would
    otherwise draw a red line along the axis.
    """
    red = [ov['matcher']['options'] for ov in o.get('overrides', []) for prop in ov['properties']
        if prop['id'] == 'color' and prop['value'].get('fixedColor') in RED_COLORS]
    for tgt in tgts:
        if o.get('stack') or any(re.search(regex, tgt['legendFormat']) for regex in red):
            tgt['expr'] = '(' + tgt['expr'] + ') > 0'


def ts(**o):
    tgts = targets(o['t'])
    hide_zero_series(o, tgts)
    p = base('timeseries', o, tgts)
    bars = o.get('bars', False)
    color = {'mode': o['cmode']} if o.get('cmode') else {'mode': 'shades', 'fixedColor': o.get('color', 'blue')}
    defaults = {'color': color,
        'unit': o.get('unit', 'short'),
        'custom': {'drawStyle': 'bars' if bars else 'line', 'lineWidth': 1 if bars else 2,
            'fillOpacity': o.get('fill', 70 if bars else 25), 'gradientMode': 'opacity', 'showPoints': 'never',
            # stacked series skip their zero samples (see hide_zero_series), bridging those gaps would invent values
            'spanNulls': False if o.get('stack') else 120000, 'lineInterpolation': 'smooth',
            'stacking': {'mode': 'normal' if o.get('stack') else 'none', 'group': 'A'}, 'axisPlacement': 'auto',
            'axisLabel': o.get('axisLabel', ''), 'axisBorderShow': False, 'axisGridShow': True, 'barAlignment': 0,
            'scaleDistribution': {'type': 'log', 'log': o['log']} if o.get('log') else {'type': 'linear'},
            'thresholdsStyle': {'mode': o.get('thrStyle', 'off')},
            'hideFrom': {'legend': False, 'tooltip': False, 'viz': False}, 'insertNulls': False},
        'mappings': [], 'thresholds': o.get('thresholds', thr(('dark-blue',)))}
    for k in ('min', 'max', 'decimals'):
        if k in o:
            defaults[k] = o[k]
    p['fieldConfig'] = {'defaults': defaults, 'overrides': o.get('overrides', [])}
    table = o.get('legendTable', False)
    p['options'] = {'legend': {'calcs': o.get('calcs', ['lastNotNull', 'max']),
        'displayMode': 'table' if table else 'list',
        'placement': 'right' if table else 'bottom', 'showLegend': True},
        'tooltip': {'mode': 'multi', 'sort': 'desc', 'hideZeros': True}}
    return p


BARGAUGE_OPTIONS = {'displayMode': 'gradient', 'orientation': 'horizontal', 'namePlacement': 'left',
    'showUnfilled': True, 'valueMode': 'color', 'sizing': 'auto', 'minVizHeight': 10, 'minVizWidth': 8,
    'maxVizHeight': 300, 'legend': {'showLegend': False, 'displayMode': 'list', 'placement': 'bottom', 'calcs': []},
    'reduceOptions': {'calcs': ['lastNotNull'], 'fields': '', 'values': False}}


def dist(**o):
    """Histogram distribution over the selected range (heatmap format de-accumulates the buckets)."""
    tgt = T('sum by (le) (increase(' + o['m'] + '_bucket{' + o['f'] + '}{RG}))', '{{le}}', format='heatmap',
        instant=True)
    p = base('bargauge', o, targets([tgt], True))
    p['fieldConfig'] = {'defaults': {'color': {'mode': 'continuous-BlPu'}, 'unit': 'short', 'min': 0,
        'noValue': o.get('noValue', 'No data in range'), 'thresholds': thr(('dark-blue',)), 'mappings': []},
        'overrides': []}
    p['options'] = BARGAUGE_OPTIONS
    p['transformations'] = [
        {'id': 'renameByRegex', 'options': {'regex': '^\\+Inf$', 'renamePattern': 'more'}},
        {'id': 'renameByRegex', 'options': {'regex': '^([0-9]+(?:\\.[0-9]{1,2})?)[0-9]*$',
            'renamePattern': '≤ $1 ' + o.get('u', 'ms')}}]
    return p


def bars(**o):
    p = base('bargauge', o, targets(o['t'], True))
    color = o.get('color')
    color_mode = {'mode': 'fixed', 'fixedColor': color} if color else {'mode': 'continuous-BlPu'}
    p['fieldConfig'] = {'defaults': {'color': color_mode,
        'unit': o.get('unit', 'short'), 'min': 0, 'noValue': o.get('noValue', 'No data in range'),
        'thresholds': thr((color or 'dark-blue',)), 'mappings': []}, 'overrides': []}
    # every series is its own frame in the order the data source returns it; turning the frames into rows lets the
    # rankings (pain index, slowest operations, ...) show the biggest value at the top
    p['transformations'] = [
        {'id': 'reduce', 'options': {'mode': 'seriesToRows', 'reducers': ['lastNotNull'], 'includeTimeField': False}},
        {'id': 'sortBy', 'options': {'fields': {}, 'sort': [{'field': 'Last *', 'desc': True}]}}]
    p['options'] = dict(BARGAUGE_OPTIONS,
        reduceOptions={'calcs': ['lastNotNull'], 'fields': '/^Last \\*$/', 'values': True})
    return p


def tl(**o):
    kind = o.get('kind', 'state-timeline')
    p = base(kind, o, targets(o['t']))
    p['fieldConfig'] = {'defaults': {'color': {'mode': o.get('cmode', 'palette-classic')},
        'custom': {'fillOpacity': 75, 'lineWidth': 0, 'hideFrom': {'legend': False, 'tooltip': False, 'viz': False},
            'insertNulls': False, 'spanNulls': False}, 'mappings': o.get('mappings', []),
        'noValue': o.get('noValue', '—'), 'thresholds': o.get('thresholds', thr(('dark-blue',))), 'unit': 'short'},
        'overrides': []}
    opts = {'alignValue': 'center', 'legend': {'showLegend': False, 'displayMode': 'list', 'placement': 'bottom'},
        'mergeValues': True, 'rowHeight': 0.85, 'showValue': o.get('showValue', 'always'),
        'tooltip': {'mode': 'single', 'sort': 'none', 'hideZeros': False}}
    if kind == 'status-history':
        opts['colWidth'] = 0.9
    p['options'] = opts
    return p


def table(**o):
    tgts = [dict(t, format='table') for t in o['t']]
    p = base('table', o, targets(tgts, True))
    p['fieldConfig'] = {'defaults': {'custom': {'align': 'auto', 'cellOptions': {'type': 'auto'}, 'inspect': False},
        'mappings': [], 'thresholds': thr(('dark-blue',)), 'noValue': o.get('noValue', '—')},
        'overrides': o.get('overrides', [])}
    p['options'] = {'showHeader': True, 'cellHeight': 'sm', 'footer': {'show': False, 'reducer': ['sum'], 'fields': ''}}
    excluded = dict({'Time': True}, **o.get('exclude', {}))
    p['transformations'] = [{'id': 'organize', 'options': {'excludeByName': excluded,
        'renameByName': o.get('rename', {})}}]
    return p


def q(p, m, f, by=''):
    """Histogram quantile of a rate."""
    return 'histogram_quantile(' + str(p) + ', sum by (le' + (', ' + by if by else '') + ') (rate(' + m + '_bucket{'\
        + f + '}{RI})))'


# consecutive GraphQL request phases that, together with the operation execution, make up the total duration
GRAPHQL_PHASES = ('preparation', 'parse', 'validation', 'input_deserialization', 'result_serialization')


def avg(m, f, by=''):
    """Average observation of a histogram (rate of sum / rate of count)."""
    b = ' by (' + by + ')' if by else ''
    return 'sum' + b + ' (rate(' + m + '_sum{' + f + '}{RI})) / sum' + b + ' (rate(' + m + '_count{' + f + '}{RI}))'


def rate(m, f, by=''):
    return 'sum' + (' by (' + by + ')' if by else '') + ' (rate(' + m + '{' + f + '}{RI}))'


def inc(m, f, by=''):
    return 'sum' + (' by (' + by + ')' if by else '') + ' (increase(' + m + '{' + f + '}{RG}))'


def as_instance(expr):
    """Copies the configurable instance label to a fixed `instance_name` label usable in legends."""
    return 'label_replace(' + expr + ', "instance_name", "$1", "{IL}", "(.*)")'


F, FC, FCN, FE, FQ = '{F}', '{FC}', '{FCN}', '{FE}', '{FQ}'
SECTIONS = []


def section(title, collapsed, lines):
    SECTIONS.append((title, collapsed, lines))


# ===================================================================================================== HEALTH & LOAD
section('🩺 Health & load — $group', False, [[
    stat(title='💚 Status', w=3, h=5, textMode='value', noValue='Unknown',
        desc='Aggregated health of all selected instances. Unhealthy = at least one health problem '
            '(JAVA_INTERNAL_ERRORS, MEMORY_SHORTAGE, INPUT_QUEUES_OVERLOADED, EXTERNAL_API_UNAVAILABLE) was active in '
            'the last interval. EVITA_DB_INTERNAL_ERRORS is informative only and does not affect readiness.',
        t=[T('max(max_over_time(io_evitadb_probe_health_problem{{F}, problem_type!="EVITA_DB_INTERNAL_ERRORS"}{RI}))',
            'Status')], thresholds=thr(('dark-green',), ('dark-red', 1)), mappings=OK_MAP('Healthy', 'Unhealthy')),
    stat(title='🏷️ Version', w=3, h=5, instant=True, color='purple', textMode='name', noValue='n/a',
        desc='evitaDB versions that ran in the selected time range. Two values = an upgrade happened in the range.',
        t=[T('count by (version) (last_over_time(io_evitadb_build_info{{F}}{RG}))', 'v{{version}}')]),
    stat(title='⏱️ Uptime', w=3, h=5, instant=True, unit='s', decimals=0, noValue='Not running',
        desc='Time since the youngest running instance started. Red = (re)started in the last 10 minutes.',
        t=[T('min(time() - process_start_time_seconds{{F}})', 'Uptime')],
        thresholds=thr(('dark-red',), ('dark-blue', 600))),
    stat(title='🫛 Instances in range', w=2, h=5, instant=True,
        desc='Distinct instances (instance label) that reported metrics in the selected range. In Kubernetes every '
            'restart creates a new pod, so more than one usually means a restart or redeploy.',
        t=[T('count(count by ({IL}) (last_over_time(io_evitadb_build_info{{F}}{RG})))', 'Instances')],
        thresholds=thr(('dark-blue',), ('purple', 2))),
    stat(title='☕ JVM errors', w=3, h=5, instant=True, decimals=0,
        desc='Internal Java errors (jvm_errors_total, e.g. OutOfMemoryError, StackOverflowError) in the range.',
        t=[T('sum(increase(jvm_errors_total{{F}}{RG})) or vector(0)', 'JVM errors')],
        thresholds=thr(('dark-green',), ('dark-red', 1))),
    stat(title='🧮 Formula cache', w=3, h=5, textMode='value', noValue='Legacy',
        desc='State of the formula result cache (evitaDB 2027.1+). It is switched off automatically after a confirmed '
            'verification mismatch. Older versions use the legacy anteroom cache and show “Legacy”.',
        t=[T('min(io_evitadb_cache_formula_cache_statistics_active{{F}})', 'Cache')],
        thresholds=thr(('semi-dark-purple',), ('dark-green', 1)),
        mappings=value_map({0: ('dark-red', 'Disabled'), 1: ('dark-green', 'Active')})),
    stat(title='🐛 evitaDB internal errors in range', w=7, h=5, instant=True, textMode='value_and_name',
        noValue='✅ None', decimals=0,
        desc='Internal evitaDB errors (io_evitadb_errors_total) by exception type in the selected range.',
        t=[T('sum by (error_type) (increase(io_evitadb_errors_total{{F}}{RG})) > 0', '{{error_type}}')],
        thresholds=thr(('dark-green',), ('dark-red', 1))),
], [
    stat(title='📚 Catalogs', w=4, h=5, graph=False, textMode='value_and_name',
        desc='Catalogs managed by the instance, corrupted catalogs (failed to load), inactive catalogs (present on '
            'disk but not loaded) and entity collections in the selected catalogs.',
        t=[T('max(io_evitadb_system_evita_statistics_catalogs{{F}})', 'Catalogs'),
            T('max(io_evitadb_system_evita_statistics_corrupted_catalogs{{F}})', 'Corrupted'),
            T('max(io_evitadb_system_evita_statistics_inactive_catalogs{{F}})', 'Inactive'),
            T('sum(max by (catalogName) (io_evitadb_storage_catalog_statistics_entity_collections{{FC}}))',
                'Collections')],
        overrides=[ov_thr('^Corrupted$', thr(('dark-blue',), ('dark-red', 1)))]),
    stat(title='💨 Queries / s', w=3, h=5, unit='reqps', t=[T(rate('io_evitadb_query_finished_total', FC), 'QPS')],
        desc='Finished queries per second (selected catalogs).'),
    stat(title='🎥 Query p95', w=3, h=5, unit='ms', thresholds=thr(('dark-blue',), ('purple', 200), ('dark-red', 1000)),
        desc='95th percentile of the total query duration.',
        t=[T(q(0.95, 'io_evitadb_query_finished_duration_milliseconds', FC), 'p95')]),
    stat(title='📤 Fetched', w=2, h=5, unit='Bps', color='semi-dark-blue',
        desc='Bytes of entity data fetched from storage by queries per second.',
        t=[T(rate('io_evitadb_query_finished_fetched_size_bytes_sum', FC), 'Fetched')]),
    stat(title='ℹ️ CPU', w=2, h=5, decimals=2, color='semi-dark-purple', desc='CPU cores consumed by the JVM.',
        t=[T(rate('process_cpu_seconds_total', F), 'cores')]),
    stat(title='🧠 Heap', w=2, h=5, unit='percentunit',
        thresholds=thr(('semi-dark-purple',), ('purple', 0.75), ('dark-red', 0.9)),
        desc='Used heap / max heap. evitaDB reports MEMORY_SHORTAGE when usage is above 90 % and old-gen GC or OOM '
            'happens.',
        t=[T('sum(jvm_memory_used_bytes{{F}, area="heap"}) / sum(jvm_memory_max_bytes{{F}, area="heap"})', 'Heap')]),
    stat(title='💱 Commits / s', w=2, h=5, decimals=2, color='dark-purple', desc='Committed transactions per second.',
        t=[T(rate('io_evitadb_transaction_transaction_finished_total', FC + ', resolution="COMMIT"'), 'TPS')]),
    stat(title='🪑 Sessions', w=2, h=5, decimals=0, desc='Active sessions (refreshed whenever a session closes).',
        t=[T('sum(io_evitadb_session_closed_active_sessions{{FC}})', 'Sessions')]),
    stat(title='✍️ WAL writes', w=2, h=5, unit='Bps', color='dark-purple',
        desc='Bytes appended to the write-ahead log per second.',
        t=[T(rate('io_evitadb_transaction_transaction_appended_to_wal_appended_wal_bytes_total', FC), 'WAL')]),
    stat(title='💽 Disk', w=2, h=5, unit='bytes', color='semi-dark-blue',
        desc='Disk space occupied by the selected catalogs.',
        t=[T('sum(max by (catalogName) (io_evitadb_storage_catalog_statistics_occupied_disk_space_bytes{{FC}}))',
            'Disk')]),
], [
    tl(title='🚑 Identified health problems', w=8, h=7, noValue='Unknown', mappings=OK_MAP('❤️', '☠️'),
        desc='Health problems over time, merged across the selected instances (a restart does not split rows). '
            'Problems are evaluated on each readiness / liveness probe call, so they appear as short pulses.',
        t=[T('max by (problem_type) (max_over_time(io_evitadb_probe_health_problem{{F}}{RI}))', '{{problem_type}}')]),
    tl(title='🌐 External API readiness', w=8, h=7, noValue='Unknown',
        mappings=value_map({0: ('dark-red', '🚫'), 1: ('dark-green', '✅')}),
        desc='Readiness of each external API (internal HTTP self-check), merged across instances.',
        t=[T('max by (api_type) (max_over_time(io_evitadb_probe_api_readiness{{F}}{RI}))', '{{api_type}}')]),
    tl(kind='status-history', title='⚒️ Background task executions', w=8, h=7, showValue='never',
        cmode='continuous-BlPu', maxDataPoints=48, desc='Background task executions started per interval, by task.',
        t=[T('sum by (taskName) (increase(io_evitadb_system_background_task_started_total{{FCN}}{RI})) > 0',
            '{{taskName}}')]),
]])

section('🐛 Errors & rejections', False, [[
    ts(title='🐛 Internal errors', w=9, h=8, bars=True, stack=True, color='red', calcs=['sum'],
        desc='Internal evitaDB and Java errors per interval by exception type.',
        t=[T('sum by (error_type) (increase(io_evitadb_errors_total{{F}}{RI})) > 0', 'evitaDB: {{error_type}}'),
            T('sum by (error_type) (increase(jvm_errors_total{{F}}{RI})) > 0', 'JVM: {{error_type}}')]),
    ts(title='🙅 Client errors', w=9, h=8, bars=True, stack=True, color='purple', calcs=['sum'],
        desc='Invalid usage reported back to clients per interval — usually a bug in the client application.',
        t=[T('sum by (error_type) (increase(io_evitadb_client_errors_total{{F}}{RI})) > 0', '{{error_type}}')]),
    ts(title='🧯 Rejected / timed-out work', w=6, h=8, bars=True, stack=True, color='orange', calcs=['sum'],
        desc='Tasks rejected by full executor queues, tasks cancelled on timeout and sessions killed for inactivity.',
        t=[T('sum by (taskName) (increase(io_evitadb_system_background_task_rejected_total{{F}}{RI})) > 0',
            'Rejected: {{taskName}}'),
            T('sum by (taskName) (increase(io_evitadb_system_background_task_timed_out_timed_out_tasks_total{{F}}{RI}))'
                ' > 0', 'Timed out: {{taskName}}'),
            T('sum(increase(io_evitadb_session_killed_total{{F}}{RI})) > 0', 'Killed sessions')],
        overrides=[ov_color('^Rejected.*', 'red')]),
]])

# ================================================================================================= QUERIES & SESSIONS
QD = 'io_evitadb_query_finished_duration_milliseconds'


def pain(label):
    part = ('sum by (' + label + ') (increase(' + QD + '_sum{{FQ}, ' + label + '!~"|N/A|unknown"}{RG})) ^ 2 / sum by ('
        + label + ') (increase(' + QD + '_count{{FQ}, ' + label + '!~"|N/A|unknown"}{RG}))')
    return 'topk(20, (' + part + ') / ignoring(' + label + ') group_left sum(' + part + ') * 100) > 0'


NO_QUERY_LABEL = 'no_exported_query_label'
pain_panel = bars(title='🩹 Pain index by $query_label', w=12, h=10, unit='percent',
    noValue='No data - export query labels via exportedQueryLabels (evitaDB 2026.3.1+)',
    desc='Share of “pain” (total time × average time) per value of an exported query label in the selected range. '
        'One panel is rendered for each query label exported via `exportedQueryLabels`; the labels are discovered from '
        'the `io_evitadb_query_exported_label_info` metric (evitaDB 2026.3.1 and newer).',
    t=[T(pain('$query_label'), '{{$query_label}}')])
pain_panel['repeat'] = 'query_label'
pain_panel['repeatDirection'] = 'h'
pain_panel['maxPerRow'] = 2

section('📰 Queries & 🪑 sessions — catalog: $catalogName, entity: $entityType', True, [[
    stat(title='🪑 Active sessions', w=3, h=5, decimals=0,
        t=[T('sum(io_evitadb_session_closed_active_sessions{{FC}})', 'Sessions')]),
    stat(title='🚪 Sessions opened / s', w=3, h=5, unit='ops', color='semi-dark-blue',
        t=[T(rate('io_evitadb_session_opened_total', FC), 'Opened')]),
    stat(title='🔪 Killed sessions', w=3, h=5, instant=True, decimals=0, thresholds=thr(('dark-blue',), ('orange', 1)),
        desc='Sessions killed for inactivity in the range — usually a client that forgets to close sessions.',
        t=[T('sum(increase(io_evitadb_session_killed_total{{FC}}{RG})) or vector(0)', 'Killed')]),
    stat(title='👵 Oldest active session', w=3, h=5, unit='s',
        thresholds=thr(('dark-blue',), ('orange', 600), ('dark-red', 3600)),
        desc='Age of the oldest session that was still open when the last session closed.',
        t=[T('max(time() - (io_evitadb_session_closed_oldest_session_timestamp_seconds{{FC}} > 0))', 'Age')]),
    stat(title='🌱 Avg session lifetime', w=3, h=5, unit='ms', color='semi-dark-purple', interval='5m',
        t=[T(avg('io_evitadb_session_closed_duration_milliseconds', FC), 'avg')]),
    stat(title='👴 p95 session lifetime', w=3, h=5, unit='ms', color='purple', interval='5m',
        t=[T(q(0.95, 'io_evitadb_session_closed_duration_milliseconds', FC), 'p95')]),
    stat(title='#️⃣ Queries / session', w=3, h=5, decimals=1,
        desc='Average number of queries per closed session (counted since evitaDB 2027.1, older versions report 0).',
        t=[T(avg('io_evitadb_session_closed_queries', FC), 'avg')]),
    stat(title='#️⃣ Mutations / session', w=3, h=5, decimals=1, color='dark-purple',
        desc='Average number of mutations per closed session (counted since evitaDB 2027.1, older versions report 0).',
        t=[T(avg('io_evitadb_session_closed_mutations', FC), 'avg')]),
], [
    ts(title='📰 Query throughput by catalog', w=8, h=9, stack=True, unit='reqps',
        t=[T(rate('io_evitadb_query_finished_total', FQ, 'catalogName'), '{{catalogName}}')]),
    ts(title='🧩 Query throughput by entity type (top 10)', w=8, h=9, stack=True, unit='reqps',
        t=[T('topk(10, ' + rate('io_evitadb_query_finished_total', FQ, 'entityType') + ')', '{{entityType}}')]),
    ts(title='🎥 Query latency quantiles', w=8, h=9, unit='ms', color='purple', log=2, fill=0,
        t=[T(q(p, QD, FQ), 'p' + str(round(p * 100))) for p in (0.5, 0.75, 0.9, 0.95, 0.99)]),
], [
    dist(title='🎥 Query latency distribution', w=6, h=10, m=QD, f=FQ,
        desc='Number of queries per latency bucket in the selected time range.'),
    ts(title='⏱️ Planning vs. execution (avg)', w=6, h=10, unit='ms', fill=0,
        desc='Average time spent building the execution plan vs. executing the chosen plan. Execution is derived as '
            'total minus planning: evitaDB up to 2026.3 measures queries answered by an empty plan from the epoch '
            'and its execution duration metric is unusable there.',
        t=[T(avg('io_evitadb_query_finished_plan_duration_milliseconds', FQ), 'Planning'),
            T('clamp_min((' + avg(QD, FQ) + ') - ('
                + avg('io_evitadb_query_finished_plan_duration_milliseconds', FQ) + '), 0)', 'Execution'),
            T(avg(QD, FQ), 'Total')], overrides=[ov_dash('^Total$', 'purple')]),
    ts(title='🧾 Records per query (avg)', w=6, h=10, log=10, fill=0,
        desc='Average number of records scanned, found (matching), fetched from storage and returned per query.',
        t=[T(avg('io_evitadb_query_finished_' + k + '_records', FQ), k.capitalize())
            for k in ('scanned', 'found', 'fetched', 'returned')]),
    ts(title='🗜️ Query complexity (avg)', w=6, h=10, log=10, fill=0, color='purple',
        desc='Average estimated vs. real computational complexity of the executed plans. A big gap means the planner '
            'estimates poorly.',
        t=[T(avg('io_evitadb_query_finished_estimated_complexity', FQ), 'Estimated'),
            T(avg('io_evitadb_query_finished_real_complexity', FQ), 'Real')]),
], [
    stat(title='💨 Queries / s', w=3, h=5, unit='reqps', t=[T(rate('io_evitadb_query_finished_total', FQ), 'QPS')]),
    stat(title='🤗 Prefetch ratio', w=3, h=5, unit='percentunit', color='purple',
        desc='Share of queries executed with the prefetch plan (entities fetched up-front, indexes bypassed).',
        t=[T(rate('io_evitadb_query_finished_total', FQ + ', prefetched="yes"') + ' / '
            + rate('io_evitadb_query_finished_total', FQ), 'Prefetched')]),
    stat(title='📤 Fetched bytes / s', w=3, h=5, unit='Bps', color='semi-dark-blue',
        t=[T(rate('io_evitadb_query_finished_fetched_size_bytes_sum', FQ), 'Fetched')]),
    stat(title='📦 Avg bytes / query', w=3, h=5, unit='bytes', color='semi-dark-purple',
        t=[T(avg('io_evitadb_query_finished_fetched_size_bytes', FQ), 'avg')]),
    stat(title='🧾 p95 returned records', w=3, h=5, decimals=0,
        t=[T(q(0.95, 'io_evitadb_query_finished_returned_records', FQ), 'p95')]),
    stat(title='🧲 Entity fetches / s', w=3, h=5, unit='ops', color='blue',
        desc='Separate entity fetches (getEntity / lazy loading) per second.',
        t=[T(rate('io_evitadb_query_entity_fetch_total', FQ), 'Fetches')]),
    stat(title='🧲 Enrichments / s', w=3, h=5, unit='ops', color='purple',
        desc='Enrichments of already fetched entities with additional data per second.',
        t=[T(rate('io_evitadb_query_entity_enrich_total', FQ), 'Enrichments')]),
    stat(title='🧲 Entity fetch p95', w=3, h=5, unit='ms', color='dark-purple',
        t=[T(q(0.95, 'io_evitadb_query_entity_fetch_duration_milliseconds', FQ), 'p95')]),
], [
    pain_panel,
    bars(title='🐢 Slowest entity types (avg)', w=12, h=10, unit='ms',
        desc='Average query duration per entity type in the selected range.',
        t=[T('topk(15, sum by (entityType) (increase(' + QD + '_sum{{FQ}}{RG})) / sum by (entityType) (increase('
            + QD + '_count{{FQ}}{RG})))', '{{entityType}}')]),
]])

# ======================================================================================================= TRANSACTIONS
TX = 'io_evitadb_transaction_transaction_'
PROP = 'io_evitadb_transaction_new_catalog_version_propagated_'
section('💱 Transactions — catalog: $catalogName', True, [[
    stat(title='💨 Commits / s', w=3, h=5, decimals=2, color='dark-purple', interval='5m',
        t=[T(rate(TX + 'finished_total', FC + ', resolution="COMMIT"'), 'TPS')]),
    stat(title='💱 Active transactions', w=3, h=5, decimals=0, interval='5m',
        desc='Started minus finished transactions, computed per instance (counters reset on restart).',
        t=[T('sum(sum by ({IL}, catalogName) (' + TX + 'started_total{{FC}}) - sum by ({IL}, catalogName) ('
            + TX + 'finished_total{{FC}}))', 'Active')]),
    stat(title='⏳ Oldest active tx', w=3, h=5, unit='s', noValue='None', interval='5m',
        thresholds=thr(('dark-blue',), ('orange', 60), ('dark-red', 300)),
        desc='Age of the oldest still running transaction.',
        t=[T('max(time() - (' + TX + 'finished_oldest_transaction_timestamp_seconds{{FC}} > 0))', 'Age')]),
    stat(title='📝 Tx spilled to disk', w=3, h=5, decimals=0, thresholds=thr(('dark-blue',), ('orange', 1)),
        desc='Transactions whose isolated WAL did not fit into off-heap memory and was written to a temporary file.',
        t=[T('sum(sum by ({IL}, catalogName) (io_evitadb_transaction_isolated_wal_file_opened_total{{FCN}}) - '
            'sum by ({IL}, catalogName) (io_evitadb_transaction_isolated_wal_file_closed_total{{FCN}}))', 'On disk')]),
    stat(title='🧠 Off-heap tx memory used', w=3, h=5, unit='percentunit',
        thresholds=thr(('semi-dark-purple',), ('orange', 0.8), ('dark-red', 0.95)),
        desc='Used / allocated off-heap memory for isolated transaction WALs.',
        t=[T('sum(io_evitadb_transaction_off_heap_memory_allocation_change_used_memory_bytes{{F}}) / '
            'sum(io_evitadb_transaction_off_heap_memory_allocation_change_allocated_memory_bytes{{F}} > 0)', 'Used')]),
    stat(title='✍️ WAL writes', w=3, h=5, unit='Bps', color='dark-purple',
        t=[T(rate(TX + 'appended_to_wal_appended_wal_bytes_total', FC), 'WAL')]),
    stat(title='♻️ WAL rotations', w=3, h=5, instant=True, decimals=0, color='semi-dark-blue',
        desc='WAL file rotations in the selected range.',
        t=[T(inc('io_evitadb_transaction_wal_rotation_total', FC) + ' or vector(0)', 'Rotations')]),
    stat(title='🔛 Go-live events', w=3, h=5, instant=True, decimals=0, color='purple',
        desc='Catalog transitions from WARM-UP to ALIVE (transactional) state in the selected range (2026.3+).',
        t=[T(inc('io_evitadb_transaction_catalog_goes_live_total', F) + ' or vector(0)', 'Go-live')]),
], [
    stat(title='⏳ Oldest WAL record', w=12, h=5, graph=False, textMode='value_and_name', unit='dateTimeFromNow',
        color='semi-dark-blue', desc='Timestamp of the oldest record still kept in the WAL per catalog.',
        t=[T('max by (catalogName) (io_evitadb_transaction_wal_statistics_oldest_wal_entry_timestamp_seconds{{FC}} > 0)'
            ' * 1000', '{{catalogName}}')]),
    ts(title='🧠 Off-heap transaction memory', w=12, h=5, unit='bytes', color='purple',
        t=[T('sum(io_evitadb_transaction_off_heap_memory_allocation_change_used_memory_bytes{{F}})', 'Used'),
            T('sum(io_evitadb_transaction_off_heap_memory_allocation_change_allocated_memory_bytes{{F}})',
                'Allocated')],
        overrides=[ov_dash('^Allocated$')]),
], [
    ts(title='✍️ Transactions finished', w=8, h=9, stack=True, unit='ops', interval='5m',
        t=[T(rate(TX + 'finished_total', FC, 'catalogName, resolution'), '{{catalogName}} – {{resolution}}')],
        overrides=[ov_color('ROLLBACK', 'red')]),
    ts(title='💥 Rollbacks & conflicts', w=8, h=9, bars=True, stack=True, color='red', calcs=['sum'],
        desc='Rolled-back transactions and detected write conflicts per interval.',
        t=[T('sum by (catalogName) (increase(' + TX + 'finished_total{{FC}, resolution="ROLLBACK"}{RI})) > 0',
            'Rollback: {{catalogName}}'),
            T('sum by (catalogName, conflictScope) (increase(' + TX + 'conflict_total{{FC}}{RI})) > 0',
                'Conflict: {{catalogName}} / {{conflictScope}}')],
        overrides=[ov_color('^Conflict.*', 'orange')]),
    ts(title='🪠 Transaction pipeline throughput', w=8, h=9, unit='ops', fill=0, interval='5m',
        desc='Transactions passing each stage of the pipeline per second. Stages diverging for a longer time mean '
            'the pipeline is lagging.',
        t=[T(rate(TX + 'accepted_total', FC), '1️⃣ Accepted'),
            T(rate(TX + 'appended_to_wal_total', FC), '2️⃣ Appended to WAL'),
            T(rate(TX + 'incorporated_to_trunk_collapsed_transactions_total', FC), '3️⃣ Incorporated into trunk'),
            T(rate(PROP + 'collapsed_transactions_total', FC), '4️⃣ Visible to sessions')]),
], [
    ts(title='⏱️ Pipeline stage latency p95', w=12, h=9, unit='ms', log=2, fill=0, color='purple', interval='5m',
        t=[T(q(0.95, TX + 'queued_duration_milliseconds', FC, 'stage'), 'Queue: {{stage}}'),
            T(q(0.95, TX + 'accepted_duration_milliseconds', FC), '1️⃣ Conflict resolution'),
            T(q(0.95, TX + 'appended_to_wal_duration_milliseconds', FC), '2️⃣ WAL append'),
            T(q(0.95, TX + 'incorporated_to_trunk_incorporation_duration_milliseconds', FC), '3️⃣ Trunk incorporation'),
            T(q(0.95, PROP + 'duration_milliseconds', FC), '4️⃣ Propagation'),
            T(q(0.95, TX + 'processed_lag_milliseconds', FC), '⏳ Commit → visible lag')],
        overrides=[by_re('Commit', [{'id': 'custom.lineWidth', 'value': 4},
            {'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'dark-purple'}}])]),
    ts(title='⚛️ Atomic mutations', w=6, h=9, unit='ops', fill=0, interval='5m',
        t=[T(rate(TX + 'appended_to_wal_appended_atomic_mutations_total', FC), 'Appended to WAL'),
            T(rate(TX + 'incorporated_to_trunk_processed_atomic_mutations_total', FC), 'Processed')]),
    ts(title='Δ Local mutations processed', w=6, h=9, unit='ops', color='purple', interval='5m',
        t=[T(rate(TX + 'incorporated_to_trunk_processed_local_mutations_total', FC, 'catalogName'),
            '{{catalogName}}')]),
], [
    dist(title='🎬 Queue time', w=4, h=10, m=TX + 'queued_duration_milliseconds', f=FC),
    dist(title='1️⃣ Conflict resolution', w=4, h=10, m=TX + 'accepted_duration_milliseconds', f=FC),
    dist(title='2️⃣ WAL append', w=4, h=10, m=TX + 'appended_to_wal_duration_milliseconds', f=FC),
    dist(title='3️⃣ Trunk incorporation', w=4, h=10, m=TX + 'incorporated_to_trunk_incorporation_duration_milliseconds',
        f=FC),
    dist(title='4️⃣ Propagation', w=4, h=10, m=PROP + 'duration_milliseconds', f=FC),
    dist(title='⏳ Commit → visible lag', w=4, h=10, m=TX + 'processed_lag_milliseconds', f=FC),
]])

# ================================================================================================================ JVM
section('💻 JVM & resources', True, [[
    table(title='☕ JVM info', w=10, h=6, exclude={'Value': True},
        rename={'instance_name': 'Instance', 'vendor': 'Vendor', 'runtime': 'Runtime', 'version': 'JVM version'},
        t=[T('max by (instance_name, vendor, runtime, version) (' + as_instance(
            'last_over_time(jvm_runtime_info{{F}}{RG})') + ')', '')]),
    tl(title='🫛 Instances over time', w=14, h=6, showValue='never', thresholds=thr(('blue',)),
        mappings=value_map({1: ('blue', 'running')}),
        desc='Which instance (and evitaDB version) was reporting metrics when. Useful to spot restarts and redeploys.',
        t=[T('count by (instance_name, version) (' + as_instance('io_evitadb_build_info{{F}}') + ')',
            '{{instance_name}} · v{{version}}')]),
], [
    ts(title='ℹ️ CPU usage', w=6, h=9, axisLabel='cores', color='purple', desc='CPU cores consumed by the JVM process.',
        t=[T(as_instance(rate('process_cpu_seconds_total', F, IL)), '{{instance_name}}')]),
    ts(title='🗑️ GC overhead', w=6, h=9, unit='percentunit', fill=0,
        desc='Share of wall-clock time spent in garbage collection (seconds per second).',
        t=[T(rate('jvm_gc_collection_seconds_sum', F, 'gc'), '{{gc}}')], overrides=[ov_color('Old', 'red')]),
    ts(title='🗑️ GC collections / s', w=6, h=9, unit='ops', bars=True, stack=True,
        t=[T(rate('jvm_gc_collection_seconds_count', F, 'gc'), '{{gc}}')], overrides=[ov_color('Old', 'red')]),
    ts(title='⚙️ JIT compilation', w=6, h=9, unit='percentunit', color='purple',
        t=[T(rate('jvm_compilation_time_seconds_total', F), 'JIT time share')]),
], [
    ts(title='🧠 Heap', w=6, h=9, unit='bytes',
        desc='Heap used / committed / max. “Old gen after GC” approximates the live data set — if it keeps growing '
            'towards max, memory is leaking or under-provisioned.',
        t=[T('sum(jvm_memory_used_bytes{{F}, area="heap"})', 'Used'),
            T('sum(jvm_memory_committed_bytes{{F}, area="heap"})', 'Committed'),
            T('sum(jvm_memory_max_bytes{{F}, area="heap"})', 'Max'),
            T('sum(jvm_memory_pool_collection_used_bytes{{F}, pool=~".*(Old|Tenured).*"})', 'Old gen after GC')],
        overrides=[ov_dash('^Max$', 'red'), ov_dash('^Committed$'),
            by_re('after GC', [{'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'purple'}},
                {'id': 'custom.lineWidth', 'value': 3}, {'id': 'custom.fillOpacity', 'value': 0}])]),
    ts(title='🧠 Heap pools', w=6, h=9, unit='bytes', stack=True, color='purple',
        t=[T('sum by (pool) (jvm_memory_pool_used_bytes{{F}, '
            'pool!~"Metaspace|Compressed Class Space|CodeHeap.*|CodeCache"})',
            '{{pool}}')]),
    ts(title='🧠 Non-heap', w=6, h=9, unit='bytes',
        t=[T('sum(jvm_memory_used_bytes{{F}, area="nonheap"})', 'Used'),
            T('sum(jvm_memory_committed_bytes{{F}, area="nonheap"})', 'Committed'),
            T('sum(jvm_memory_pool_used_bytes{{F}, pool="Metaspace"})', 'Metaspace')],
        overrides=[ov_dash('^Committed$')]),
    ts(title='🧠 Direct & mapped buffers', w=6, h=9, unit='bytes', color='purple',
        desc='Off-heap NIO buffers used for transactional off-heap WAL buffers and file I/O.',
        t=[T('sum by (pool) (jvm_buffer_pool_used_bytes{{F}, pool=~"direct|mapped"})', 'Used: {{pool}}'),
            T('sum by (pool) (jvm_buffer_pool_capacity_bytes{{F}, pool=~"direct|mapped"})', 'Capacity: {{pool}}')],
        overrides=[ov_dash('^Capacity.*')]),
], [
    ts(title='🧵 Threads by state', w=8, h=8, stack=True,
        t=[T('sum by (state) (jvm_threads_state{{F}})', '{{state}}'),
            T('sum(jvm_threads_deadlocked{{F}}) > 0', 'DEADLOCKED')], overrides=[ov_color('DEADLOCKED', 'red')]),
    ts(title='🧵 New threads / s', w=8, h=8, unit='ops', color='purple',
        t=[T(rate('jvm_threads_started_total', F), 'Started')]),
    ts(title='📂 File descriptors', w=8, h=8, log=10, fill=0,
        t=[T('sum(process_open_fds{{F}})', 'Open'), T('max(process_max_fds{{F}})', 'Max')],
        overrides=[ov_dash('^Max$', 'red')]),
]])


# ======================================================================================================= THREAD POOLS
def pool(n, label, task, emoji):
    m = 'io_evitadb_system_' + n + '_statistics_'
    tasks = [T(rate(m + 'completed_total', F), 'Completed')]
    if task:
        tasks.append(T(rate('io_evitadb_system_background_task_rejected_total', F + ', taskName="' + task + '"')
            + ' or vector(0)', 'Rejected'))
    tasks.append(T('sum(' + m + 'queued{{F}})', 'Queued'))
    return (
        ts(title=emoji + ' ' + label + ' tasks', w=8, h=9, unit='ops', fill=0, t=tasks,
            desc='Completed and rejected tasks of the ' + label.lower() + ' executor per second, plus tasks waiting '
                'in its queue (right axis).',
            overrides=[ov_color('^Rejected$', 'red'), ov_right('^Queued$', 'short')]),
        ts(title='👷 ' + label + ' workers', w=8, h=9, fill=0, color='purple',
            t=[T('sum(' + m + 'active{{F}})', 'Active'), T('sum(' + m + 'pool_size{{F}})', 'Allocated'),
                T('max(' + m + 'largest_pool_size{{F}})', 'Peak'), T('max(' + m + 'pool_max{{F}})', 'Max')],
            overrides=[ov_dash('^Max$', 'red'), by_re('^Active$', [{'id': 'custom.fillOpacity', 'value': 40}])]))


A, B, C = pool('request_thread_pool', 'Request', 'request', '📰'), \
    pool('transaction_thread_pool', 'Transaction', 'transaction', '💱'), \
    pool('scheduled_executor', 'Scheduled', None, '⏲️')
section('🪡 Thread pools', True, [[A[0], B[0], C[0]], [A[1], B[1], C[1]], [
    ts(title='🪣 Queue saturation', w=24, h=7, unit='percentunit', min=0, max=1, fill=10, thrStyle='line+area',
        thresholds=thr(('transparent',), ('orange', 0.5), ('red', 0.9)),
        desc='Queued tasks / (queued + remaining capacity). Reaching 100 % means new tasks are rejected '
            '(INPUT_QUEUES_OVERLOADED).',
        t=[T('sum(io_evitadb_system_' + n + '_statistics_queued{{F}}) / (sum(io_evitadb_system_' + n
            + '_statistics_queued{{F}}) + sum(io_evitadb_system_' + n + '_statistics_queue_remaining{{F}}))',
            n.split('_')[0]) for n in ('request_thread_pool', 'transaction_thread_pool', 'scheduled_executor')]),
]])

# ============================================================================================================ STORAGE
OI = 'io_evitadb_storage_offset_index_'
BY, LG = 'catalogName, name', '{{catalogName}} / {{name}}'
section('🗃️ Storage — catalog: $catalogName, collections: $entityType', True, [[
    stat(title='📚 Catalogs & collections', w=5, h=5, graph=False, textMode='value_and_name',
        t=[T('max(io_evitadb_system_evita_statistics_catalogs{{F}})', 'Catalogs'),
            T('max(io_evitadb_system_evita_statistics_corrupted_catalogs{{F}})', 'Corrupted'),
            T('max(io_evitadb_system_evita_statistics_inactive_catalogs{{F}})', 'Inactive'),
            T('sum(max by (catalogName) (io_evitadb_storage_catalog_statistics_entity_collections{{FC}}))',
                'Collections')],
        overrides=[ov_thr('^Corrupted$', thr(('dark-blue',), ('dark-red', 1)))]),
    stat(title='💽 Size on disk', w=6, h=5, textMode='value_and_name', unit='bytes', color='semi-dark-blue',
        t=[T('max by (catalogName) (io_evitadb_storage_catalog_statistics_occupied_disk_space_bytes{{FC}})',
            '{{catalogName}}')]),
    stat(title='🕰️ Retained history', w=6, h=5, textMode='value_and_name', unit='bytes', color='purple',
        noValue='Since 2026.3',
        desc='Disk space occupied by historical data kept for time travel, compared to the configured limit.',
        t=[T('max by (catalogName) (io_evitadb_storage_catalog_statistics_retained_history_size_bytes{{FC}})',
            '{{catalogName}}'),
            T('max(io_evitadb_system_evita_statistics_time_travel_size_limit_bytes{{F}})', 'Limit')]),
    stat(title='⏳ Farthest time travel', w=7, h=5, graph=False, textMode='value_and_name', unit='dateTimeFromNow',
        color='dark-purple', desc='Timestamp of the oldest catalog version still available for time travel / backup.',
        t=[T('max by (catalogName) (io_evitadb_storage_catalog_statistics_oldest_catalog_version_timestamp_seconds'
            '{{FC}} > 0) * 1000', '{{catalogName}}')]),
], [
    ts(title='💽 Collection size on disk', w=8, h=9, unit='bytes', fill=0,
        t=[T('max by (' + BY + ') (' + OI + 'flush_disk_size_bytes{{FE}})', LG),
            T('max(io_evitadb_system_evita_statistics_compaction_file_size_threshold_bytes{{F}})',
                'Compaction size threshold')], overrides=[ov_dash('threshold', 'red')]),
    ts(title='🧠 Collection index size in memory (estimate)', w=8, h=9, unit='bytes', fill=0, color='purple',
        t=[T('max by (' + BY + ') (' + OI + 'flush_estimated_memory_size_bytes{{FE}})', LG)]),
    ts(title='👀 Active records', w=8, h=9, fill=0,
        t=[T('max by (' + BY + ') (' + OI + 'flush_active_records{{FE}})', LG)]),
], [
    ts(title='🗑️ Disk waste', w=8, h=9, unit='percentunit', min=0, max=1, fill=0, color='purple',
        desc='Share of the data file occupied by obsolete record versions. Compaction kicks in when it exceeds the '
            'threshold (1 − minimal active record share) and the file is bigger than the size threshold.',
        t=[T('1 - (max by (' + BY + ') (' + OI + 'flush_active_disk_size_bytes{{FE}}) / max by (' + BY + ') ('
            + OI + 'flush_disk_size_bytes{{FE}} > 0))', LG),
            T('1 - max(io_evitadb_system_evita_statistics_compaction_minimal_active_record_share_percent{{F}}) / 100',
                'Compaction threshold')], overrides=[ov_dash('threshold', 'red')]),
    ts(title='🙀 Records waiting for flush', w=8, h=9, fill=0,
        t=[T('max by (' + BY + ') (' + OI + 'non_flushed_records{{FE}}) > 0', LG)]),
    ts(title='🙀 Size of records waiting for flush', w=8, h=9, unit='bytes', fill=0, color='purple',
        t=[T('max by (' + BY + ') (' + OI + 'non_flushed_record_size_bytes{{FE}}) > 0', LG)]),
], [
    ts(title='⚖️ Storage record types', w=8, h=9, log=10, fill=0,
        t=[T('sum by (recordType) (max by (catalogName, name, recordType) (' + OI
            + 'record_type_count_changed_records{{FE}}))', '{{recordType}}')]),
    ts(title='⚖️ Biggest record', w=8, h=9, unit='bytes', fill=0, color='purple',
        t=[T('max by (' + BY + ') (' + OI + 'flush_max_record_size{{FE}})', LG)]),
    bars(title='🪚 File compactions in range', w=8, h=9, noValue='No compactions',
        t=[T('sort_desc(sum by (' + BY + ') (increase(io_evitadb_storage_data_file_compact_total{{FE}}{RG})) > 0)',
            LG)]),
], [
    dist(title='💾 Flush duration', w=6, h=9, m=OI + 'flush_duration_milliseconds', f=FE),
    dist(title='🪚 Compaction duration', w=6, h=9, m='io_evitadb_storage_data_file_compact_duration_milliseconds',
        f=FE, noValue='No compactions'),
    ts(title='🧷 Checkpoint cadence & fence depth', w=6, h=9, unit='ms', fill=0, interval='5m',
        desc='Cadence = time between completed checkpoints; fence depth = how long the oldest change covered by a '
            'checkpoint waited for it.',
        t=[T('max by (catalogName) (io_evitadb_storage_catalog_checkpoint_cadence_milliseconds{{FC}})',
            'Cadence: {{catalogName}}'),
            T('max by (catalogName) (io_evitadb_storage_catalog_checkpoint_fence_depth_milliseconds{{FC}})',
                'Fence depth: {{catalogName}}')], overrides=[ov_color('^Fence', 'purple')]),
    ts(title='🧷 Checkpoint device force', w=6, h=9, unit='ms', fill=0, color='purple', interval='5m',
        desc='Time spent forcing (fsync) data files to the device per checkpoint and number of files forced '
            '(right axis).',
        t=[T('max by (catalogName) (io_evitadb_storage_catalog_checkpoint_force_duration_milliseconds{{FC}})',
            'Force: {{catalogName}}'),
            T('max by (catalogName) (io_evitadb_storage_catalog_checkpoint_files_forced{{FC}})',
                'Files: {{catalogName}}')],
        overrides=[ov_right('^Files', 'short')]),
], [
    ts(title='🔎 Open read handles', w=8, h=8, fill=0,
        desc='Read-only file handles currently open (opened − closed, per instance) vs. the configured limit.',
        t=[T('sum by (catalogName) (sum by ({IL}, catalogName, fileType, name) (io_evitadb_storage_read_only_handle_'
            'opened_total{{FC}}) - (sum by ({IL}, catalogName, fileType, name) (io_evitadb_storage_read_only_handle_'
            'closed_total{{FC}}) or sum by ({IL}, catalogName, fileType, name) (io_evitadb_storage_read_only_handle_'
            'opened_total{{FC}}) * 0))', '{{catalogName}}'),
            T('max(io_evitadb_system_evita_statistics_read_only_handles_limit{{F}})', 'Limit')],
        overrides=[ov_dash('^Limit$', 'red')]),
    ts(title='🗯️ WAL locations cached', w=8, h=8, fill=0, color='purple',
        t=[T('max by (catalogName) (io_evitadb_transaction_wal_cache_size_changed_locations_cached{{FCN}})',
            '{{catalogName}}')]),
    ts(title='📥 Write buffers', w=8, h=8, fill=0,
        desc='Borrowed and idle output frame buffers and the memory they occupy (right axis).',
        t=[T('sum(io_evitadb_storage_observable_output_change_opened_buffers{{F}})', 'Buffers'),
            T('sum(io_evitadb_storage_observable_output_change_occupied_memory_bytes{{F}})', 'Memory')],
        overrides=[ov_right('^Memory$', 'bytes'), ov_color('^Memory$', 'purple')]),
]])

# ============================================================================================================== CACHE
FCS = 'io_evitadb_cache_formula_cache_statistics_'
NV = 'Since 2027.1'


def cr(k):
    return rate(FCS + k + '_total', F)


section('🧮 Cache', True, [[
    stat(title='🧮 Formula cache', w=3, h=5, textMode='value', noValue=NV,
        desc='Formula result cache state (2027.1+). Switches to Disabled after shutdown or a confirmed verification '
            'mismatch.',
        t=[T('min(' + FCS + 'active{{F}})', 'State')], thresholds=thr(('semi-dark-purple',), ('dark-green', 1)),
        mappings=value_map({0: ('dark-red', 'Disabled'), 1: ('dark-green', 'Active')})),
    stat(title='🎯 Hit ratio', w=3, h=5, unit='percentunit', noValue=NV,
        t=[T(cr('hits') + ' / (' + cr('hits') + ' + ' + cr('misses') + ')', 'Hit ratio')]),
    stat(title='🔍 Verified hits', w=3, h=5, unit='percentunit', color='purple', noValue=NV,
        desc='Share of cache hits that were verified by an independent recomputation.',
        t=[T(cr('verified_hits') + ' / ' + cr('hits'), 'Verified')]),
    stat(title='📦 Entries', w=3, h=5, color='semi-dark-blue', noValue=NV,
        t=[T('sum(' + FCS + 'entries{{F}})', 'Entries')]),
    stat(title='🪣 Cache fill', w=4, h=5, unit='percentunit', noValue=NV,
        thresholds=thr(('semi-dark-purple',), ('purple', 0.9)),
        t=[T('sum(' + FCS + 'weighted_size_bytes{{F}}) / sum(' + FCS + 'maximum_weight_bytes{{F}} > 0)', 'Fill')]),
    stat(title='💥 Verification mismatches', w=4, h=5, instant=True, decimals=0, noValue=NV,
        thresholds=thr(('dark-green',), ('dark-red', 1)),
        desc='Confirmed differences between a cached result and its recomputation in the selected range. Any value '
            '> 0 is a correctness bug and disables the cache.',
        t=[T('sum(increase(' + FCS + 'mismatches_total{{F}}{RG}))', 'Mismatches')]),
    stat(title='♊ Duplicate computation', w=4, h=5, unit='suffix: ms/s', decimals=1, color='dark-purple', noValue=NV,
        desc='Time spent computing results that another thread computed concurrently (wasted work), in ms per second.',
        t=[T(cr('duplicate_compute_millis'), 'Wasted')]),
], [
    ts(title='🎯 Hits & misses / s', w=8, h=9, unit='ops', fill=15,
        t=[T(cr('hits'), 'Hits'), T(cr('misses'), 'Misses'), T(cr('verified_hits'), 'Verified hits')],
        overrides=[ov_color('^Misses$', 'purple'), ov_dash('^Verified')]),
    ts(title='📥 Admissions & evictions / s', w=8, h=9, unit='ops', fill=0, color='purple',
        t=[T(cr('admissions'), 'Unique admissions'), T(cr('duplicate_admissions'), 'Duplicate admissions'),
            T(cr('evictions'), 'Evictions')]),
    ts(title='🪣 Cache weight', w=8, h=9, unit='bytes',
        t=[T('sum(' + FCS + 'weighted_size_bytes{{F}})', 'Retained'),
            T('max(' + FCS + 'maximum_weight_bytes{{F}})', 'Maximum'),
            T('sum(' + FCS + 'entries{{F}})', 'Entries'), T(cr('evicted_weight_bytes'), 'Evicted / s')],
        overrides=[ov_dash('^Maximum$', 'purple'), ov_right('^Entries$', 'short'),
            by_re('^Evicted', [{'id': 'unit', 'value': 'Bps'}, {'id': 'custom.axisPlacement', 'value': 'hidden'},
                {'id': 'custom.fillOpacity', 'value': 0}])]),
], [
    ts(title='🚧 Bypasses & refusals / s', w=8, h=9, unit='ops', fill=0,
        desc='Lookups that bypassed the cache (prefetch plans, transactional sessions) and results refused because '
            'they were too big or could not be sized.',
        t=[T(cr('prefetch_bypasses'), 'Prefetch bypass'), T(cr('transaction_bypasses'), 'Transaction bypass'),
            T(cr('refused_oversized'), 'Refused: oversized'), T(cr('refused_unsized'), 'Refused: unsized')],
        overrides=[ov_color('^Refused', 'purple')]),
    ts(title='⏱️ Verification & duplicate work', w=8, h=9, unit='suffix: ms/s', fill=0, color='purple',
        t=[T(cr('verification_millis'), 'Verification'), T(cr('duplicate_compute_millis'), 'Duplicate computation'),
            T(cr('duplicate_bytes'), 'Duplicate bytes / s')], overrides=[ov_right('bytes', 'Bps')]),
    table(title='💥 Mismatches by formula', w=8, h=9, noValue='✅ No mismatches',
        rename={'catalogName': 'Catalog', 'entityType': 'Entity type', 'formulaClass': 'Formula',
            'Value': 'Mismatches'},
        t=[T('sum by (catalogName, entityType, formulaClass) (increase(io_evitadb_cache_formula_cache_mismatch_total'
            '{{F}}{RG})) > 0', '')],
        overrides=[{'matcher': {'id': 'byName', 'options': 'Mismatches'},
            'properties': [{'id': 'custom.cellOptions', 'value': {'type': 'color-background'}},
                {'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'dark-red'}}]}]),
], [
    ts(title='🛋️ Legacy cache: anteroom records', w=8, h=7, fill=20,
        desc='Cacheable records collecting usage statistics before admission (legacy cache, up to 2026.3).',
        t=[T('sum(io_evitadb_cache_anteroom_record_statistics_updated_records{{F}})', 'In anteroom'),
            T('max(io_evitadb_system_evita_statistics_cache_anteroom_record_limit{{F}})', 'Limit')],
        overrides=[ov_dash('^Limit$', 'purple')]),
    ts(title='🛋️ Legacy cache: anteroom wasted / s', w=8, h=7, unit='ops', color='purple',
        desc='Anteroom flushes that threw away collected statistics (legacy cache, up to 2026.3).',
        t=[T(rate('io_evitadb_cache_anteroom_wasted_total', F), 'Wasted')]),
    stat(title='🛋️ Legacy cache configuration', w=8, h=7, graph=False, textMode='value_and_name',
        color='semi-dark-purple', noValue='Not available (2027.1+)',
        t=[T('max(io_evitadb_system_evita_statistics_cache_size_in_bytes{{F}})', 'Max size'),
            T('max(io_evitadb_system_evita_statistics_cache_anteroom_record_limit{{F}})', 'Anteroom limit'),
            T('max(io_evitadb_system_evita_statistics_cache_reevaluation_seconds{{F}})', 'Re-evaluation')],
        overrides=[by_re('^Max size$', [{'id': 'unit', 'value': 'bytes'}]),
            by_re('^Re-evaluation$', [{'id': 'unit', 'value': 's'}])]),
]])

# ======================================================================================================== HTTP SERVER
RQ = 'io_evitadb_external_api_request_'
section('🔌 HTTP server (all APIs)', True, [[
    stat(title='#️⃣ Requests / s', w=4, h=5, unit='reqps', t=[T(rate(RQ + 'total', F), 'RPS')]),
    stat(title='💥 Failed requests', w=4, h=5, unit='percentunit',
        thresholds=thr(('dark-blue',), ('orange', 0.01), ('dark-red', 0.05)),
        desc='Share of requests that ended with ERROR, TIMED_OUT or CANCELLED.',
        t=[T(rate(RQ + 'total', F + ', requestResult!="SUCCESS"') + ' / ' + rate(RQ + 'total', F), 'Failed')]),
    stat(title='🎥 Request p95', w=4, h=5, unit='ms', color='purple',
        t=[T(q(0.95, RQ + 'duration_milliseconds', F), 'p95')]),
    stat(title='🔗 Open connections', w=4, h=5, color='semi-dark-blue',
        t=[T('sum(armeria_server_connections{{F}})', 'Connections')]),
    stat(title='🫷 Event-loop pending tasks', w=4, h=5,
        thresholds=thr(('dark-blue',), ('orange', 50), ('dark-red', 500)),
        desc='Tasks waiting in the Netty event loops. Growing values mean the I/O threads cannot keep up.',
        t=[T('sum(armeria_netty_worker_event_loop_pending_tasks{{F}})', 'Pending')]),
    stat(title='🛡️ HTTP/2 abuse in range', w=4, h=5, instant=True, textMode='value_and_name', decimals=0,
        thresholds=thr(('dark-green',), ('dark-red', 1)),
        desc='Connections closed with an erroneous GOAWAY and detected RST_STREAM floods (possible HTTP/2 rapid-reset '
            'attack or a misbehaving client).',
        t=[T(inc('io_evitadb_external_api_http2_go_away_total', F) + ' or vector(0)', 'GOAWAY'),
            T(inc('io_evitadb_external_api_http2_rst_flood_total', F) + ' or vector(0)', 'RST floods')]),
], [
    ts(title='⚡ Requests by API', w=8, h=10, stack=True, unit='reqps', t=[T(rate(RQ + 'total', F, 'api'), '{{api}}')]),
    ts(title='🚦 Requests by result', w=8, h=10, stack=True, unit='reqps',
        t=[T(rate(RQ + 'total', F, 'requestResult'), '{{requestResult}}')],
        overrides=[ov_color('^SUCCESS$', 'green'), ov_color('^ERROR$', 'red'), ov_color('^TIMED_OUT$', 'dark-red'),
            ov_color('^CANCELLED$', 'purple')]),
    dist(title='⚡ Request latency distribution', w=8, h=10, m=RQ + 'duration_milliseconds', f=F),
], [
    ts(title='🎥 Request p95 by API', w=8, h=9, unit='ms', log=2, fill=0, color='purple',
        t=[T(q(0.95, RQ + 'duration_milliseconds', F, 'api'), '{{api}}')]),
    ts(title='📦 Request / response size p95', w=8, h=9, unit='bytes', fill=0,
        t=[T(q(0.95, RQ + 'request_length_bytes', F), 'Request'),
            T(q(0.95, RQ + 'response_length_bytes', F), 'Response')],
        overrides=[ov_color('^Response$', 'purple')]),
    ts(title='🕰️ Connection lifespan', w=8, h=9, unit='s', fill=0,
        t=[T('max by (quantile, protocol) (armeria_server_connections_lifespan_seconds{{F}, quantile=~"0.5|0.9|0.99"})',
            'q{{quantile}} {{protocol}}')]),
], [
    stat(title='🔐 TLS certificate expires in', w=4, h=8, instant=True, unit='d', noValue='No TLS',
        thresholds=thr(('dark-red',), ('orange', 14), ('dark-green', 30)),
        t=[T('min(armeria_server_certificate_tls_certificate_validity_days{{F}})', 'Days')]),
    ts(title='🔢 HTTP status codes', w=20, h=8, stack=True, unit='reqps',
        t=[T(rate(RQ + 'total', F, 'httpStatusCode'), '{{httpStatusCode}}')],
        overrides=[ov_color('^5..$', 'red'), ov_color('^4..$', 'orange'), ov_color('^2..$', 'green')]),
]])

# ============================================================================================================ GRAPHQL
GQ = 'io_evitadb_external_api_graphql_request_executed_'
GD = FCN + ', graphQLInstanceType="DATA"'
GDQ = GD + ', graphQLOperationType="QUERY", responseStatus="OK"'
GOP = GD + ', operationName!~"|N/A|unknown"'
GSUM = 'sum by (operationName) (increase(' + GQ + 'duration_milliseconds_sum{' + GOP + '}{RG}))'
GCNT = 'sum by (operationName) (increase(' + GQ + 'duration_milliseconds_count{' + GOP + '}{RG}))'
section('🔌 GraphQL requests — catalog: $catalogName', True, [[
    stat(title='#️⃣ Requests / s', w=4, h=5, unit='reqps', t=[T(rate(GQ + 'total', FCN), 'RPS')]),
    stat(title='🎥 p95 latency', w=4, h=5, unit='ms', color='purple',
        t=[T(q(0.95, GQ + 'duration_milliseconds', FCN), 'p95')]),
    stat(title='💥 Error ratio', w=4, h=5, unit='percentunit',
        thresholds=thr(('dark-blue',), ('orange', 0.01), ('dark-red', 0.05)),
        t=[T(rate(GQ + 'total', FCN + ', responseStatus!="OK"') + ' / ' + rate(GQ + 'total', FCN), 'Errors')]),
    stat(title='⌛ Timeouts / s', w=4, h=5, unit='reqps', thresholds=thr(('dark-blue',), ('dark-red', 0.001)),
        t=[T(rate(GQ + 'total', FCN + ', responseStatus="TIMEOUT"') + ' or vector(0)', 'Timeouts')]),
    stat(title='🧮 API overhead share', w=4, h=5, unit='percentunit', color='semi-dark-purple',
        desc='Share of the request time spent in the GraphQL layer (parsing, validation, serialization …) instead of '
            'evitaDB query execution.',
        t=[T('sum(rate(' + GQ + 'execution_api_overhead_duration_milliseconds_sum{' + GD + '}{RI})) / sum(rate('
            + GQ + 'duration_milliseconds_sum{' + GD + '}{RI}))', 'Overhead')]),
    stat(title='🌳 Root fields / request', w=4, h=5, decimals=1,
        desc='Number of root fields (queries) processed in a single GraphQL request.',
        t=[T('avg(' + GQ + 'root_fields_processed{' + GD + '})', 'Root fields')]),
], [
    ts(title='🧾 Operations (top 15)', w=8, h=10, stack=True, unit='reqps',
        t=[T('topk(15, ' + rate(GQ + 'total', GD, 'operationName') + ')', '{{operationName}}')]),
    ts(title='📰 Throughput by catalog & API', w=8, h=10, stack=True, unit='reqps',
        t=[T(rate(GQ + 'total', FCN, 'catalogName, graphQLInstanceType'),
            '{{catalogName}} – {{graphQLInstanceType}}')]),
    ts(title='⚡ Responses by status', w=8, h=10, stack=True, unit='reqps',
        t=[T(rate(GQ + 'total', FCN, 'responseStatus'), '{{responseStatus}}')],
        overrides=[ov_color('^OK$', 'green'), ov_color('^ERROR$', 'red'), ov_color('^TIMEOUT$', 'dark-red')]),
], [
    bars(title='🐢 Top 20 slowest operations (avg)', w=6, h=12, unit='ms',
        t=[T('topk(20, ' + GSUM + ' / ' + GCNT + ')', '{{operationName}}')]),
    bars(title='🩹 GraphQL pain index', w=6, h=12, unit='percent',
        desc='Share of total “pain” (total time × average time) per operation in the selected range.',
        t=[T('topk(20, (' + GSUM + ' ^ 2 / ' + GCNT + ') / ignoring(operationName) group_left sum(' + GSUM + ' ^ 2 / '
            + GCNT + ') * 100) > 0', '{{operationName}}')]),
    dist(title='⚡ Data API latency', w=4, h=12, m=GQ + 'duration_milliseconds', f=GD),
    dist(title='⚙️ Successful query execution', w=4, h=12, m=GQ + 'operation_execution_duration_milliseconds', f=GDQ,
        desc='Requests per operation execution bucket. evitaDB 2026.2 puts requests whose execution start was not '
            'recorded into the last (+Inf) bucket.'),
    dist(title='🧮 API overhead', w=4, h=12, m=GQ + 'execution_api_overhead_duration_milliseconds', f=GDQ),
], [
    ts(title='⏱️ Request phases (avg, Data API)', w=24, h=9, unit='ms', log=2, fill=0, legendTable=True,
        calcs=['mean', 'max'],
        desc='Average duration of the request phases. Operation execution is derived as the total duration minus '
            'the other consecutive phases: evitaDB 2026.2 measures it from the epoch when the start of the execution '
            'was not recorded.',
        t=[T(avg(GQ + m + '_duration_milliseconds', GD), label) for m, label in (
            ('preparation', 'Preparation'), ('parse', 'Parsing'), ('validation', 'Validation'),
            ('input_deserialization', 'Input deserialization'),
            ('internal_evitadb_input_reconstruction', 'evitaDB input reconstruction'))]
        + [T('clamp_min((' + avg(GQ + 'duration_milliseconds', GD) + ')' + ''.join(
            ' - (' + avg(GQ + m + '_duration_milliseconds', GD) + ')' for m in GRAPHQL_PHASES) + ', 0)',
            'Operation execution')]
        + [T(avg(GQ + m + '_duration_milliseconds', GD), label) for m, label in (
            ('result_serialization', 'Result serialization'), ('execution_api_overhead', 'API overhead'))]),
]])

GI = 'io_evitadb_external_api_graphql_instance_built_'
section('🔌 GraphQL API instances', True, [[
    bars(title='📜 Schema DSL lines', w=5, h=12,
        t=[T('max by (catalogName, graphQLInstanceType) (last_over_time(' + GI
            + 'graph_ql_schema_dsl_lines{{FCN}}{RG}))',
            '{{catalogName}} – {{graphQLInstanceType}}')]),
    ts(title='🏗️ API instance builds', w=7, h=12, bars=True, stack=True, calcs=['sum'],
        t=[T('sum by (catalogName, graphQLInstanceType, buildType) (increase(' + GI + 'total{{FCN}}{RI})) > 0',
            '{{catalogName}} – {{graphQLInstanceType}} ({{buildType}})')]),
    *[dist(title=e + ' ' + n + ' API build', w=4, h=12, m=GI + 'graph_ql_instance_build_duration_milliseconds',
        f=FCN + ', graphQLInstanceType="' + n.upper() + '"', noValue='No builds in range')
        for e, n in (('⚙️', 'System'), ('📰', 'Data'), ('📐', 'Schema'))],
]])

# =============================================================================================================== REST
RE = 'io_evitadb_external_api_rest_request_executed_'
RD = FCN + ', restInstanceType="CATALOG"'
RDQ = RD + ', restOperationType="QUERY", responseStatus="OK"'
section('🔌 REST requests — catalog: $catalogName', True, [[
    stat(title='#️⃣ Requests / s', w=6, h=5, unit='reqps', t=[T(rate(RE + 'total', FCN), 'RPS')]),
    stat(title='🎥 p95 latency', w=6, h=5, unit='ms', color='purple',
        t=[T(q(0.95, RE + 'duration_milliseconds', FCN), 'p95')]),
    stat(title='💥 Error ratio', w=6, h=5, unit='percentunit',
        thresholds=thr(('dark-blue',), ('orange', 0.01), ('dark-red', 0.05)),
        t=[T(rate(RE + 'total', FCN + ', responseStatus!="OK"') + ' / ' + rate(RE + 'total', FCN), 'Errors')]),
    stat(title='🧮 API overhead share', w=6, h=5, unit='percentunit', color='semi-dark-purple',
        t=[T('sum(rate(' + RE + 'execution_api_overhead_duration_milliseconds_sum{' + RD + '}{RI})) / sum(rate('
            + RE + 'duration_milliseconds_sum{' + RD + '}{RI}))', 'Overhead')]),
], [
    ts(title='🧾 Operations (top 15)', w=8, h=10, stack=True, unit='reqps',
        t=[T('topk(15, ' + rate(RE + 'total', FCN, 'operationId') + ')', '{{operationId}}')]),
    ts(title='📰 Throughput by catalog & operation type', w=8, h=10, stack=True, unit='reqps',
        t=[T(rate(RE + 'total', FCN, 'catalogName, restInstanceType, restOperationType'),
            '{{catalogName}} – {{restInstanceType}} {{restOperationType}}')]),
    ts(title='⚡ Responses by status', w=8, h=10, stack=True, unit='reqps',
        t=[T(rate(RE + 'total', FCN, 'responseStatus'), '{{responseStatus}}')],
        overrides=[ov_color('^OK$', 'green'), ov_color('^ERROR$', 'red'), ov_color('^TIMEOUT$', 'dark-red')]),
], [
    bars(title='🐢 Top 20 slowest operations (avg)', w=8, h=12, unit='ms',
        t=[T('topk(20, sum by (operationId) (increase(' + RE + 'duration_milliseconds_sum{{FCN}}{RG})) / sum by '
            '(operationId) (increase(' + RE + 'duration_milliseconds_count{{FCN}}{RG})))', '{{operationId}}')]),
    dist(title='⚡ Catalog API latency', w=5, h=12, m=RE + 'duration_milliseconds', f=RD),
    dist(title='⚙️ Successful query execution', w=5, h=12, m=RE + 'operation_execution_duration_milliseconds', f=RDQ),
    dist(title='🧮 API overhead', w=6, h=12, m=RE + 'execution_api_overhead_duration_milliseconds', f=RDQ),
], [
    ts(title='⏱️ Request phases (avg, Catalog API)', w=24, h=8, unit='ms', log=2, fill=0, legendTable=True,
        calcs=['mean', 'max'],
        t=[T(avg(RE + m + '_duration_milliseconds', RD), label) for m, label in (
            ('input_deserialization', 'Input deserialization'),
            ('internal_evitadb_input_reconstruction', 'evitaDB input reconstruction'),
            ('operation_execution', 'Operation execution'), ('result_serialization', 'Result serialization'),
            ('execution_api_overhead', 'API overhead'))]),
]])

RIB = 'io_evitadb_external_api_rest_instance_built_'
section('🔌 REST API instances', True, [[
    bars(title='📜 Schema DSL lines', w=5, h=12,
        t=[T('max by (catalogName, restInstanceType) (last_over_time(' + RIB + 'rest_schema_dsl_lines{{FCN}}{RG}))',
            '{{catalogName}} – {{restInstanceType}}')]),
    bars(title='🔗 Registered endpoints', w=4, h=12,
        t=[T('max by (catalogName, restInstanceType) (last_over_time(' + RIB + 'registered_rest_endpoints{{FCN}}{RG}))',
            '{{catalogName}} – {{restInstanceType}}')]),
    ts(title='🏗️ API instance builds', w=7, h=12, bars=True, stack=True, calcs=['sum'],
        t=[T('sum by (catalogName, restInstanceType, buildType) (increase(' + RIB + 'total{{FCN}}{RI})) > 0',
            '{{catalogName}} – {{restInstanceType}} ({{buildType}})')]),
    dist(title='⚙️ System API build', w=4, h=12, m=RIB + 'rest_instance_build_duration_milliseconds',
        f=FCN + ', restInstanceType="SYSTEM"', noValue='No builds in range'),
    dist(title='📰 Catalog API build', w=4, h=12, m=RIB + 'rest_instance_build_duration_milliseconds',
        f=FCN + ', restInstanceType="CATALOG"', noValue='No builds in range'),
]])

# =============================================================================================================== gRPC
GP = 'io_evitadb_api_grpc_evita_procedure_called_'


def short(expr):
    """Shortens the fully qualified gRPC service class name to its simple name in the `service` label."""
    return 'label_replace(' + expr + ', "service", "$1", "serviceName", ".*\\\\.(.+)")'


section('🔌 gRPC (all catalogs)', True, [[
    stat(title='#️⃣ Calls / s', w=4, h=5, unit='reqps', t=[T(rate(GP + 'total', F), 'Calls')],
        desc='gRPC metrics carry no catalog label, so the catalog filter does not apply here.'),
    stat(title='🎥 p95 latency', w=4, h=5, unit='ms', color='purple',
        t=[T(q(0.95, GP + 'duration_milliseconds', F), 'p95')]),
    stat(title='💥 Error ratio', w=4, h=5, unit='percentunit',
        thresholds=thr(('dark-blue',), ('orange', 0.01), ('dark-red', 0.05)),
        t=[T(rate(GP + 'total', F + ', grpcResponseStatus!="OK"') + ' / ' + rate(GP + 'total', F), 'Errors')]),
    stat(title='📡 Streaming calls / s', w=6, h=5, unit='reqps', textMode='value_and_name', color='semi-dark-blue',
        desc='Streaming calls by the side that initiated them.',
        t=[T(rate(GP + 'total', F + ', initiator="CLIENT"'), 'Client'),
            T(rate(GP + 'total', F + ', initiator="SERVER"'), 'Server')]),
    stat(title='🚫 Cancelled calls / s', w=6, h=5, unit='reqps', thresholds=thr(('dark-blue',), ('orange', 0.01)),
        t=[T(rate(GP + 'total', F + ', grpcResponseStatus="CANCELLED"') + ' or vector(0)', 'Cancelled')]),
], [
    ts(title='⚡ Responses by status', w=8, h=11, stack=True, unit='reqps',
        t=[T(rate(GP + 'total', F, 'grpcResponseStatus'), '{{grpcResponseStatus}}')],
        overrides=[ov_color('^OK$', 'green'), ov_color('^ERROR$', 'red'), ov_color('^CANCELLED$', 'purple')]),
    ts(title='⚡ Throughput by procedure (top 15)', w=10, h=11, stack=True, unit='reqps', legendTable=True,
        calcs=['mean'],
        t=[T('topk(15, ' + short(rate(GP + 'total', F, 'serviceName, procedureName')) + ')',
            '{{service}}.{{procedureName}}')]),
    dist(title='⚡ gRPC latency', w=6, h=11, m=GP + 'duration_milliseconds', f=F),
], [
    bars(title='🐢 Slowest procedures (avg)', w=12, h=10, unit='ms',
        t=[T('topk(15, ' + short('sum by (serviceName, procedureName) (increase(' + GP + 'duration_milliseconds_sum'
            '{{F}}{RG})) / sum by (serviceName, procedureName) (increase(' + GP + 'duration_milliseconds_count'
            '{{F}}{RG}))') + ')', '{{service}}.{{procedureName}}')]),
    ts(title='🎥 p95 by procedure (top 10)', w=12, h=10, unit='ms', log=2, fill=0, color='purple',
        t=[T('topk(10, ' + short(q(0.95, GP + 'duration_milliseconds', F, 'serviceName, procedureName')) + ')',
            '{{service}}.{{procedureName}}')]),
]])

# ================================================================================================================ CDC
CDC = 'io_evitadb_cdc_change_catalog_capture_statistics_'
RB = 'io_evitadb_system_ring_buffer_statistics_'
section('🔁 Change data capture', True, [[
    ts(title='📢 Publishers', w=4, h=10,
        t=[T('max by (catalogName) (' + CDC + 'shared_publishers{{FC}})', '{{catalogName}}')]),
    ts(title='👂 Subscribers', w=5, h=10,
        desc='Lagging subscribers read from the WAL because they fell out of the in-memory ring buffer.',
        t=[T('max by (catalogName) (' + CDC + 'subscribers{{FC}})', '{{catalogName}}'),
            T('max by (catalogName) (' + CDC + 'lagging_subscribers{{FC}}) > 0', 'Lagging: {{catalogName}}')],
        overrides=[ov_color('^Lagging', 'red')]),
    ts(title='📨 Events published / s', w=5, h=10, stack=True, unit='ops',
        t=[T(rate(CDC + 'events_published_total', FC, 'catalogName'), '{{catalogName}}')]),
    ts(title='📨 Events by area / s', w=5, h=10, stack=True, unit='ops', color='purple',
        t=[T(rate(CDC + 'per_area_events_published_total', FC, 'catalogName, area'), '{{catalogName}} {{area}}')]),
    ts(title='📨 Events by entity type / s (top 10)', w=5, h=10, stack=True, unit='ops',
        t=[T('topk(10, ' + rate(CDC + 'per_entity_type_events_published_total', FC, 'catalogName, entityType') + ')',
            '{{catalogName}} {{entityType}}')]),
], [
    ts(title='💍 Ring buffer occupancy', w=12, h=8, fill=15,
        desc='Items present in the CDC ring buffer and how many are still available to subscribers.',
        t=[T('max by (catalogName) (' + RB + 'items_present{{FCN}})', 'Present: {{catalogName}}'),
            T('max by (catalogName) (' + RB + 'items_available{{FCN}})', 'Available: {{catalogName}}')],
        overrides=[ov_dash('^Available')]),
    ts(title='💍 Ring buffer traffic / s', w=12, h=8, unit='ops', fill=0, color='purple',
        t=[T(rate(RB + 'items_accepted_total', FCN), 'Accepted'), T(rate(RB + 'items_copied_total', FCN), 'Copied'),
            T(rate(RB + 'items_scanned_total', FCN), 'Scanned')]),
]])

# ================================================================================================== TRAFFIC RECORDING
TR = 'io_evitadb_store_traffic_traffic_recorder_statistics_'
TS = 'io_evitadb_store_traffic_traffic_recorder_skipped_records_'
NV = 'Since 2026.3'
section('🎙️ Traffic recording', True, [[
    stat(title='🎙️ Recording', w=4, h=5, textMode='value', thresholds=thr(('semi-dark-blue',), ('dark-purple', 1)),
        mappings=value_map({0: ('semi-dark-blue', 'Disabled'), 1: ('dark-purple', 'Enabled')}),
        t=[T('max(io_evitadb_system_evita_statistics_traffic_recording_enabled{{F}})', 'State')]),
    stat(title='🪑 Recorded sessions', w=4, h=5, noValue=NV, t=[T('sum(' + TR + 'active_sessions{{FCN}})', 'Active')]),
    stat(title='📝 Records / s', w=4, h=5, unit='ops', color='purple', noValue=NV,
        t=[T(rate(TR + 'recorded_records_total', FCN), 'Records')]),
    stat(title='🕳️ Missed records', w=4, h=5, instant=True, decimals=0, noValue=NV,
        thresholds=thr(('dark-green',), ('dark-red', 1)),
        desc='Records not persisted in the selected range for reasons other than sampling (memory / disk shortage, '
            'I/O or serialization errors).',
        t=[T('sum(increase(' + TS + 'missed_records_total{{FCN}, reason!="SAMPLING"}{RG}))', 'Missed')]),
    stat(title='🧱 Memory blocks used', w=4, h=5, unit='percentunit', noValue=NV,
        thresholds=thr(('semi-dark-purple',), ('orange', 0.8), ('dark-red', 0.95)),
        t=[T('sum(' + TR + 'used_memory_blocks{{FCN}}) / sum(' + TR + 'total_memory_blocks{{FCN}} > 0)', 'Used')]),
    stat(title='💾 Disk buffer used', w=4, h=5, unit='bytes', color='semi-dark-blue', noValue=NV,
        t=[T('sum(' + TR + 'disk_buffer_used_bytes{{FCN}})', 'Disk buffer')]),
], [
    ts(title='📝 Recorded records / s', w=8, h=9, stack=True, unit='ops',
        t=[T(rate(TR + 'recorded_records_total', FCN, 'catalogName'), '{{catalogName}}'),
            T(rate(TR + 'created_sessions_total', FCN), 'Sessions created'),
            T(rate(TR + 'finished_sessions_total', FCN), 'Sessions finished')],
        overrides=[by_re('^Sessions', [{'id': 'custom.stacking', 'value': {'mode': 'none', 'group': 'A'}},
            {'id': 'custom.fillOpacity', 'value': 0},
            {'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'purple'}}])]),
    ts(title='🕳️ Skipped records & dropped sessions / s', w=8, h=9, unit='ops', bars=True, stack=True, color='orange',
        t=[T('sum by (reason) (rate(' + TS + 'missed_records_total{{FCN}}{RI})) > 0', 'Missed: {{reason}}'),
            T('sum by (reason) (rate(' + TS + 'dropped_sessions_total{{FCN}}{RI})) > 0',
                'Dropped sessions: {{reason}}')],
        overrides=[by_re('^(Missed|Dropped sessions): (?!SAMPLING).*',
            [{'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'red'}}])]),
    ts(title='🧱 Recorder memory & disk', w=8, h=9, fill=0,
        t=[T('sum(' + TR + 'used_memory_blocks{{FCN}})', 'Used blocks'),
            T('sum(' + TR + 'total_memory_blocks{{FCN}})', 'Total blocks'),
            T('sum(' + TR + 'finalized_sessions_backlog{{FCN}})', 'Finalized backlog'),
            T('sum(' + TR + 'disk_resident_sessions{{FCN}})', 'Disk-resident sessions'),
            T(rate(TR + 'disk_bytes_appended_total', FCN), 'Disk writes')],
        overrides=[ov_dash('^Total blocks$'), ov_right('^Disk writes$', 'Bps'), ov_color('^Disk writes$', 'purple')]),
]])

# ========================================================================================================== READINESS
RP = 'io_evitadb_external_api_readiness_'
section('🧪 Readiness probes debugging', True, [[
    ts(title='🧪 Probe invocations', w=10, h=12, bars=True, stack=True, calcs=['sum'],
        t=[T('sum by (api, probeResult) (increase(' + RP + 'total{{F}, prospective="SERVER"}{RI}))',
            '{{api}} – {{probeResult}}')],
        overrides=[by_re('–(?! READY).*$', [{'id': 'color', 'value': {'mode': 'fixed', 'fixedColor': 'red'}}])]),
    ts(title='🎥 Probe p95 (client vs. server view)', w=8, h=12, unit='ms', fill=0, color='purple',
        desc='Client view includes HTTP client timeouts; server view is the real probe duration.',
        t=[T(q(0.95, RP + 'duration_milliseconds', F, 'api, prospective'), '{{api}} ({{prospective}})')]),
    dist(title='⚡ Probe latency (client)', w=6, h=12, m=RP + 'duration_milliseconds', f=F + ', prospective="CLIENT"'),
]])


# ============================================================================================================ ASSEMBLY
def variable(name, label, query, description, multi=True, regex='', hide=0):
    v = {'name': name, 'label': label, 'type': 'query', 'datasource': DS, 'definition': query,
        'query': {'qryType': 3 if query.startswith('query_result(') else 1, 'query': query,
            'refId': 'PrometheusVariableQueryEditor-VariableQuery'},
        'refresh': 2, 'sort': 1, 'multi': multi, 'includeAll': multi, 'regex': regex, 'hide': hide,
        'description': description, 'options': [], 'current': {}}
    if multi:
        v['allValue'] = '.*'
        v['current'] = {'selected': True, 'text': ['All'], 'value': ['$__all']}
    return v


def constant(name, label, value, description):
    return {'name': name, 'label': label, 'type': 'constant', 'query': value, 'hide': 2, 'description': description,
        'current': {'selected': True, 'text': value, 'value': value}, 'options': [{'selected': True, 'text': value,
            'value': value}]}


# Query histograms multiply their buckets by every exported query label, so on a deployment with many label values
# a long time range may select more raw samples than the server allows (VictoriaMetrics rejects the whole query once
# `-search.maxSamplesPerQuery`, 1e9 by default, is exceeded). No formula avoids that - the limit counts samples read
# from storage before any function runs - so the affected panels name the remedy in their title instead.
SAMPLE_HINT_METRIC = 'io_evitadb_query_finished_duration_milliseconds_bucket'
SAMPLE_HINT_TEXT = '⏳ shorten range'
SAMPLE_HINT_LIMIT = '8e8'


def add_sample_hint(panel):
    exprs = ' '.join(t.get('expr', '') for t in panel.get('targets', []))
    if 'io_evitadb_query_finished_' not in exprs or '_bucket' not in exprs:
        return
    panel['title'] += ' ${sample_hint}'
    panel['description'] = (panel.get('description', '') + ' A ⏳ in the title means the selected range likely '
        'exceeds the samples-per-query limit of the data source for this deployment (many exported query label '
        'values multiply the histogram buckets); if the panel shows an error, shorten the time range.').strip()


def sample_hint_query():
    # always resolves to exactly one value - a variable whose query returns nothing keeps its previous value, so the
    # hint would outlive a switch to a shorter range; the zero-width space renders as nothing in the panel titles
    return ('query_result((label_replace(vector(1), "hint", "' + SAMPLE_HINT_TEXT + '", "", "") and on () '
        '(count(' + SAMPLE_HINT_METRIC + '{' + GL + '="$group"}) * $__range_s / 30 > ' + SAMPLE_HINT_LIMIT + ')) '
        'or on () label_replace(vector(0), "hint", "\u200b", "", ""))')


def build():
    panels, pid, y = [], 1, 0
    for title, collapsed, lines in SECTIONS:
        row = {'type': 'row', 'title': title, 'collapsed': collapsed, 'id': pid,
            'gridPos': {'h': 1, 'w': 24, 'x': 0, 'y': y},
            'panels': []}
        pid += 1
        panels.append(row)
        row_y = y
        y += 1
        inner = []
        for line in lines:
            x, height = 0, 0
            for p in line:
                p = json.loads(json.dumps(p))
                p['id'] = pid
                pid += 1
                p['gridPos'] = {'x': x, 'y': y, 'w': p.pop('w'), 'h': p.pop('h')}
                add_sample_hint(p)
                x += p['gridPos']['w']
                height = max(height, p['gridPos']['h'])
                inner.append(p)
            if x != 24:
                sys.exit('Line in section "' + title + '" is ' + str(x) + ' columns wide, expected 24')
            y += height
        if collapsed:
            row['panels'] = inner
            y = row_y + 1
        else:
            panels.extend(inner)

    sel = GL + '="$group", ' + IL + '=~"$instance"'
    templating = [
        {'name': 'datasource', 'label': '📡 Data source', 'type': 'datasource', 'query': 'prometheus', 'refresh': 1,
            'regex': '', 'hide': 0, 'current': {}, 'options': [],
            'description': 'Prometheus (or compatible) data source that scrapes the evitaDB observability endpoint.'},
        constant('group_label', 'Group label', 'job',
            'Name of the label that identifies one evitaDB deployment (the same server across restarts). `job` in a '
            'plain Prometheus scrape configuration; change it if your relabeling uses another label.'),
        constant('instance_label', 'Instance label', 'instance',
            'Name of the label that identifies one evitaDB process. `instance` in a plain Prometheus scrape '
            'configuration; `pod` is a good choice in Kubernetes.'),
        {'name': 'sample_hint', 'label': 'Sample limit hint', 'type': 'query', 'datasource': DS, 'hide': 2,
            'skipUrlSync': True,
            'refresh': 2, 'multi': False, 'includeAll': False, 'sort': 0, 'options': [], 'current': {},
            'regex': '/hint="([^"]*)"/',
            'definition': sample_hint_query(),
            'query': {'qryType': 3, 'query': sample_hint_query(),
                'refId': 'PrometheusVariableQueryEditor-VariableQuery'},
            'description': 'Non-empty when the time range times the number of query histogram series (assuming a 30s '
                'scrape interval) exceeds ' + SAMPLE_HINT_LIMIT + ' samples - 80 % of the VictoriaMetrics default '
                '`-search.maxSamplesPerQuery`. Shown in the titles of the panels built from query histograms.'},
        variable('group', '🏷️ Deployment', 'label_values(io_evitadb_build_info, ' + GL + ')',
            'evitaDB deployment — the values of the label configured in the `group_label` constant.', multi=False),
        # never empty: a repeated panel over a variable without values makes Grafana reload the dashboard endlessly,
        # so servers without the info metric (older than 2026.3.1) or without exported labels yield a placeholder
        variable('query_label', 'Exported query labels',
            'query_result(max by (dimension) (io_evitadb_query_exported_label_info{' + GL + '="$group"}) or on () '
            'label_replace(vector(0), "dimension", "' + NO_QUERY_LABEL + '", "", ""))',
            'Dimensions of the query labels exported via `exportedQueryLabels`, discovered from the '
            '`io_evitadb_query_exported_label_info` metric (evitaDB 2026.3.1 and newer). One pain index panel is '
            'rendered for each of them.', hide=2, regex='/dimension="([^"]+)"/'),
        variable('instance', '🫛 Instance', 'label_values(io_evitadb_build_info{' + GL + '="$group"}, ' + IL + ')',
            'evitaDB process / pod. “All” = every instance that ran in the selected time range, so the history '
            'survives restarts.'),
        variable('catalogName', '📚 Catalog',
            'label_values(io_evitadb_storage_catalog_statistics_entity_collections{' + sel + '}, catalogName)',
            'Catalog. Temporary catalogs created during catalog replacement (name_<millis>) are hidden.',
            regex='/^(?!N\\/A$)(?!.+_[0-9]{13}$).+$/'),
        variable('entityType', '🧩 Entity type',
            'label_values(io_evitadb_storage_offset_index_flush_disk_size_bytes{' + sel
            + ', catalogName=~"$catalogName", '
            'fileType="ENTITY_COLLECTION"}, name)', 'Entity collection. Applies to query and storage panels.'),
    ]
    annotations = [
        {'builtIn': 1, 'datasource': {'type': 'grafana', 'uid': '-- Grafana --'}, 'enable': True, 'hide': True,
            'iconColor': 'rgba(0, 211, 255, 1)', 'name': 'Annotations & Alerts', 'type': 'dashboard'},
        {'name': '🔄 Instance started', 'datasource': DS, 'enable': True, 'hide': False, 'iconColor': 'purple',
            # the start time is read from the series value, so the query does not depend on the step (a fixed
            # step over a long range exceeds the point limit of Prometheus / VictoriaMetrics and the annotations
            # silently disappear)
            'expr': E(as_instance('max by ({IL}) (process_start_time_seconds{{F}})') + ' * 1000'),
            'step': '5m', 'titleFormat': '🔄 Instance started', 'textFormat': '{{instance_name}}',
            'useValueForTime': True},
        {'name': '🏷️ Version change', 'datasource': DS, 'enable': True, 'hide': False, 'iconColor': 'blue',
            # start of the earliest instance running each version within the window
            'expr': E('min by (version) (min_over_time((process_start_time_seconds{{F}} * on (' + GL + ', {IL}) '
                'group_left (version) io_evitadb_build_info{{F}})[$__range:5m])) * 1000'),
            'step': '5m', 'titleFormat': '🏷️ evitaDB version', 'textFormat': 'v{{version}}', 'useValueForTime': True},
    ]
    return {
        'uid': 'evitadb-overview', 'title': 'evitaDB', 'tags': ['evitaDB', 'database'], 'editable': True,
        'description': 'Health, load and internals of an evitaDB server. Generated by '
            'tools/grafana/generate_dashboard.py in the evitaDB repository.',
        'graphTooltip': 1, 'refresh': '1m', 'schemaVersion': 41, 'time': {'from': 'now-3h', 'to': 'now'},
        'timepicker': {}, 'timezone': 'browser', 'fiscalYearStartMonth': 0, 'liveNow': False, 'links': [],
        'annotations': {'list': annotations}, 'templating': {'list': templating}, 'panels': panels,
    }


if __name__ == '__main__':
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    target = os.path.join(root, 'docker', 'observability', 'grafana', 'dashboards', 'evitadb.json')
    if len(sys.argv) > 1:
        target = sys.argv[1]
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, 'w', encoding='utf-8') as f:
        json.dump(build(), f, ensure_ascii=False, indent=1)
        f.write('\n')
    print('Dashboard written to ' + target)
