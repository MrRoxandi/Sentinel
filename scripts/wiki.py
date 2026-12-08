# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Roxandi
"""Builds the GitHub wiki pages from docs/. Run from the repository root: python scripts/wiki.py <wiki-checkout>"""
import re, posixpath, sys, pathlib
out = pathlib.Path(sys.argv[1]); out.mkdir(exist_ok=True)
sections = {
 'Getting started': [('getting-started/installation.md','Installation')],
 'Configuration': [('configuration/config.md','config.yml'),('configuration/messengers.md','messengers.yml'),
                   ('configuration/roles.md','roles.yml'),('configuration/messages.md','Messages')],
 'Administration': [('administration/commands.md','Commands and permissions'),('administration/logging.md','Logging and debug mode')],
 'Features': [('features/totp.md','TOTP codes'),('features/four-eyes.md','Second admin approval'),
              ('features/auth-integrations.md','Primary authentication'),('features/history.md','Login history'),
              ('features/geoip.md','GeoIP country risk'),('features/linked-roles.md','Discord Linked Roles'),
              ('features/cluster.md','Cluster mode'),('features/metrics.md','Metrics')],
 'Development': [('development/design.md','Design'),('development/addons.md','Addons')],
}
pages = {path: title.replace(' ','-') for items in sections.values() for path, title in items}
pages['README.md'] = 'Home'
missing = [str(p) for p in pathlib.Path('docs').rglob('*.md') if p.relative_to('docs').as_posix() not in pages]
assert not missing, missing
for path, page in pages.items():
    text = pathlib.Path('docs', path).read_text(encoding='utf-8')
    def link(m):
        target = posixpath.normpath(posixpath.join(posixpath.dirname(path), m[1]))
        return f']({pages[target]}{m[2] or ""})'
    text = re.sub(r'\]\((?!https?:)([^)#]+\.md)(#[^)]*)?\)', link, text)
    (out/f'{page}.md').write_text(text, encoding='utf-8', newline='\n')
side = ['**[Home](Home)**','']
for name, items in sections.items():
    side += [f'**{name}**',''] + [f'- [{t}]({pages[p]})' for p, t in items] + ['']
(out/'_Sidebar.md').write_text('\n'.join(side), encoding='utf-8', newline='\n')
print(len(list(out.glob('*.md'))), 'pages')
