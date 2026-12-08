#!/usr/bin/env python3
"""
Lightweight Android XML Layout Previewer (Zero external dependencies).
Parses Android layout XMLs, strings, colors, dimens, and vector drawables
into a faithful Material 3 HTML/CSS preview without Android Studio or Java.

Usage:
  python3 scripts/preview_layout.py                # Serve interactive preview on http://localhost:8765
  python3 scripts/preview_layout.py --out out.html # Write standalone HTML file
  python3 scripts/preview_layout.py path/to/layout.xml --out out.html
"""

from __future__ import annotations

import argparse
import html
import http.server
import os
import re
import socketserver
import sys
import webbrowser
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Optional, Tuple

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
APP_NS = "{http://schemas.android.com/apk/res-auto}"
TOOLS_NS = "{http://schemas.android.com/tools}"


class ResourceResolver:
    def __init__(self, res_dir: Path) -> None:
        self.res_dir = res_dir
        self.strings: Dict[str, str] = {}
        self.colors: Dict[str, str] = {}
        self.dimens: Dict[str, str] = {}
        self._load_values()

    def _load_values(self) -> None:
        values_dir = self.res_dir / "values"
        if not values_dir.is_dir():
            return
        for xml_file in sorted(values_dir.glob("*.xml")):
            try:
                tree = ET.parse(xml_file)
            except ET.ParseError:
                continue
            root = tree.getroot()
            for child in root:
                name = child.attrib.get("name")
                if not name:
                    continue
                text = "".join(child.itertext()).strip()
                if child.tag == "string":
                    self.strings[name] = text.replace("\\'", "'").replace('\\"', '"')
                elif child.tag == "color":
                    self.colors[name] = self._normalize_color(text)
                elif child.tag == "dimen":
                    self.dimens[name] = text

    @staticmethod
    def _normalize_color(val: str) -> str:
        val = val.strip()
        if not val.startswith("#"):
            return val
        hex_part = val[1:]
        if len(hex_part) == 8:
            # Android #AARRGGBB -> CSS #RRGGBBAA
            aa, rr, gg, bb = hex_part[0:2], hex_part[2:4], hex_part[4:6], hex_part[6:8]
            return f"#{rr}{gg}{bb}{aa}"
        return val

    def resolve_text(self, val: Optional[str]) -> str:
        if not val:
            return ""
        if val.startswith("@string/"):
            key = val[len("@string/"):]
            return self.strings.get(key, key)
        return val

    def resolve_color(self, val: Optional[str]) -> Optional[str]:
        if not val:
            return None
        if val.startswith("#"):
            return self._normalize_color(val)
        if val.startswith("@color/"):
            key = val[len("@color/"):]
            return self.colors.get(key)
        if val.startswith("@android:color/"):
            key = val[len("@android:color/"):]
            builtin = {
                "white": "#ffffff",
                "black": "#000000",
                "transparent": "transparent",
                "holo_green_dark": "#669900",
                "holo_red_dark": "#cc0000",
                "darker_gray": "#aaaaaa",
            }
            return builtin.get(key)
        if val.startswith("?attr/") or val.startswith("?android:attr/"):
            attr = val.split("/")[-1]
            mapping = {
                "colorSurface": "var(--md-surface)",
                "colorOnSurface": "var(--md-on-surface)",
                "colorOnSurfaceVariant": "var(--md-on-surface-variant)",
                "colorOutlineVariant": "var(--md-outline-variant)",
                "colorError": "var(--md-error)",
                "colorPrimary": "var(--md-primary)",
                "textColorSecondary": "var(--md-on-surface-variant)",
                "selectableItemBackground": "transparent",
                "selectableItemBackgroundBorderless": "transparent",
            }
            return mapping.get(attr)
        return None

    def resolve_dimen(self, val: Optional[str]) -> Optional[str]:
        if not val:
            return None
        if val.startswith("@dimen/"):
            val = self.dimens.get(val[len("@dimen/"):], "0dp")
        m = re.match(r"^(-?\d+(?:\.\d+)?)(dp|dip|sp|px)$", val.strip())
        if m:
            num, unit = m.group(1), m.group(2)
            return f"{num}px"
        return None

    def resolve_drawable_svg(self, val: Optional[str]) -> Optional[str]:
        if not val:
            return None
        if val == "@android:drawable/ic_menu_delete":
            return (
                '<svg viewBox="0 0 24 24" width="20" height="20" fill="currentColor">'
                '<path d="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"/>'
                "</svg>"
            )
        if val.startswith("@drawable/"):
            name = val[len("@drawable/"):]
            xml_path = self.res_dir / "drawable" / f"{name}.xml"
            if xml_path.is_file():
                try:
                    root = ET.parse(xml_path).getroot()
                    if root.tag == "vector":
                        vw = root.attrib.get(f"{ANDROID_NS}viewportWidth", "24")
                        vh = root.attrib.get(f"{ANDROID_NS}viewportHeight", "24")
                        paths = []
                        for p in root.findall("path"):
                            d = p.attrib.get(f"{ANDROID_NS}pathData", "")
                            if d:
                                paths.append(f'<path d="{html.escape(d)}"/>')
                        return f'<svg viewBox="0 0 {vw} {vh}" width="22" height="22" fill="currentColor">{"".join(paths)}</svg>'
                except ET.ParseError:
                    pass
        return None


def attr(el: ET.Element, name: str, ns: str = ANDROID_NS) -> Optional[str]:
    return el.attrib.get(f"{ns}{name}")


def clean_id(raw: Optional[str]) -> str:
    if not raw:
        return ""
    return raw.split("/")[-1]


def style_str(props: Dict[str, str]) -> str:
    return "; ".join(f"{k}: {v}" for k, v in props.items() if v)


class FragmentNavigationScanner:
    """Scans Kotlin/Java code & navigation XMLs ONLY for click listeners that show another Fragment."""

    def __init__(self, src_dir: Path, res_dir: Path) -> None:
        self.src_dir = src_dir
        self.res_dir = res_dir
        self.fragment_to_layout: Dict[str, str] = {}
        self.nav_id_to_fragment: Dict[str, str] = {}
        self.nav_action_to_dest: Dict[str, str] = {}
        # view_id -> (fragment_class, target_layout)
        self.click_to_fragment: Dict[str, Tuple[str, str]] = {}
        self._scan()

    def _scan(self) -> None:
        self._scan_navigation_xmls()
        code_files = list(self.src_dir.rglob("*.kt")) + list(self.src_dir.rglob("*.java"))
        for f in code_files:
            self._index_fragment_layouts(f)
        for f in code_files:
            self._scan_click_listeners(f)

    def _scan_navigation_xmls(self) -> None:
        nav_dir = self.res_dir / "navigation"
        if not nav_dir.is_dir():
            return
        for xml_file in nav_dir.glob("*.xml"):
            try:
                root = ET.parse(xml_file).getroot()
            except ET.ParseError:
                continue
            for frag in root.iter("fragment"):
                fid = clean_id(frag.attrib.get(f"{ANDROID_NS}id"))
                fname = (frag.attrib.get(f"{ANDROID_NS}name") or "").split(".")[-1]
                tlayout = clean_id(frag.attrib.get(f"{TOOLS_NS}layout"))
                if fid and fname:
                    self.nav_id_to_fragment[fid] = fname
                if fname and tlayout:
                    self.fragment_to_layout[fname] = tlayout
            for action in root.iter("action"):
                aid = clean_id(action.attrib.get(f"{ANDROID_NS}id"))
                dest = clean_id(action.attrib.get(f"{APP_NS}destination"))
                if aid and dest:
                    self.nav_action_to_dest[aid] = dest

    def _index_fragment_layouts(self, file_path: Path) -> None:
        text = file_path.read_text(encoding="utf-8", errors="ignore")
        class_match = re.search(r"\bclass\s+(\w*Fragment\w*)\b", text)
        if not class_match:
            return
        frag_name = class_match.group(1)
        layout_match = re.search(r"R\.layout\.([A-Za-z0-9_]+)", text)
        if layout_match:
            self.fragment_to_layout[frag_name] = layout_match.group(1)
            return
        binding_match = re.search(r"\b([A-Z]\w*Binding)\.inflate\(", text)
        if binding_match:
            # Convert FragmentFooBinding -> fragment_foo
            raw = binding_match.group(1)[:-len("Binding")]
            snake = re.sub(r"(?<!^)(?=[A-Z])", "_", raw).lower()
            self.fragment_to_layout[frag_name] = snake

    @staticmethod
    def _camel_to_snake(name: str) -> str:
        return re.sub(r"(?<!^)(?=[A-Z])", "_", name).lower()

    @staticmethod
    def _extract_brace_block(text: str, open_brace_idx: int) -> str:
        depth = 0
        for i in range(open_brace_idx, len(text)):
            if text[i] == "{":
                depth += 1
            elif text[i] == "}":
                depth -= 1
                if depth == 0:
                    return text[open_brace_idx + 1 : i]
        return ""

    def _scan_click_listeners(self, file_path: Path) -> None:
        text = file_path.read_text(encoding="utf-8", errors="ignore")
        var_to_id: Dict[str, str] = {}
        for m in re.finditer(r"(\w+)\s*=\s*(?:\w+\.)?findViewById(?:<[^>]+>)?\(\s*R\.id\.([A-Za-z0-9_]+)\s*\)", text):
            var_to_id[m.group(1)] = m.group(2)

        pattern = re.compile(
            r"(?:findViewById(?:<[^>]+>)?\(\s*R\.id\.([A-Za-z0-9_]+)\s*\)|(?:binding\.)?(\w+))"
            r"\.setOnClickListener\s*\{"
        )
        for m in pattern.finditer(text):
            direct_id = m.group(1)
            var_name = m.group(2)
            view_id = direct_id or var_to_id.get(var_name or "")
            if not view_id and var_name:
                # Support ViewBinding camelCase -> snake_case or exact ID
                view_id = self._camel_to_snake(var_name)

            brace_idx = m.end() - 1
            body = self._extract_brace_block(text, brace_idx)
            if not body or not view_id:
                continue

            target = self._detect_fragment_target(body)
            if target:
                self.click_to_fragment[view_id] = target

    def _detect_fragment_target(self, body: str) -> Optional[Tuple[str, str]]:
        # 1. FragmentTransaction replace/add(..., FooFragment(...))
        tx_match = re.search(
            r"(?:supportFragmentManager|parentFragmentManager|childFragmentManager|fragmentManager)"
            r"[\s\S]*?\.(?:replace|add)\([^,]+,\s*([A-Z]\w*Fragment\w*)\s*(?:\(|\.)",
            body,
        )
        if tx_match:
            frag = tx_match.group(1)
            layout = self.fragment_to_layout.get(frag)
            if layout:
                return (frag, layout)

        # 2. DialogFragment / Fragment .show(...)
        show_match = re.search(r"\b([A-Z]\w*Fragment\w*)\s*(?:\([^)]*\)|\.newInstance\([^)]*\))\s*\.show\(", body)
        if show_match:
            frag = show_match.group(1)
            layout = self.fragment_to_layout.get(frag)
            if layout:
                return (frag, layout)

        # 3. Navigation Component: findNavController(...).navigate(R.id.xxx)
        nav_match = re.search(r"findNavController\([^)]*\)\s*\.navigate\(\s*R\.id\.([A-Za-z0-9_]+)", body)
        if nav_match:
            nav_id = nav_match.group(1)
            dest_id = self.nav_action_to_dest.get(nav_id, nav_id)
            frag = self.nav_id_to_fragment.get(dest_id)
            if frag and frag in self.fragment_to_layout:
                return (frag, self.fragment_to_layout[frag])

        return None


class LayoutRenderer:
    def __init__(self, res: ResourceResolver, nav_scanner: Optional[FragmentNavigationScanner] = None) -> None:
        self.res = res
        self.nav_scanner = nav_scanner

    def render_file(self, xml_path: Path) -> str:
        tree = ET.parse(xml_path)
        root = tree.getroot()
        return self.render_node(root, parent_tag=None, parent_orient="vertical")

    def _box_styles(self, el: ET.Element, parent_tag: Optional[str], parent_orient: str) -> Tuple[Dict[str, str], List[str]]:
        s: Dict[str, str] = {}
        classes: List[str] = []

        w = attr(el, "layout_width") or "wrap_content"
        h = attr(el, "layout_height") or "wrap_content"
        weight = attr(el, "layout_weight")

        # Width
        if w == "match_parent" or w == "fill_parent":
            if parent_orient == "horizontal":
                s["flex"] = "1 1 auto"
            else:
                s["width"] = "100%"
        elif w == "0dp":
            if weight:
                s["flex"] = f"{weight} 1 0px"
                s["min-width"] = "0"
            elif parent_tag == "ConstraintLayout":
                s["width"] = "100%"
        elif w != "wrap_content":
            dim = self.res.resolve_dimen(w)
            if dim:
                s["width"] = dim
                s["flex-shrink"] = "0"

        # Height
        if h == "match_parent" or h == "fill_parent":
            if parent_tag is None:
                s["height"] = "100%"
            elif parent_orient == "vertical":
                s["flex"] = "1 1 auto"
            else:
                s["height"] = "100%"
        elif h == "0dp":
            if weight:
                s["flex"] = f"{weight} 1 0px"
                s["min-height"] = "0"
            elif parent_tag == "ConstraintLayout":
                s["flex"] = "1 1 0px"
                s["min-height"] = "0"
        elif h != "wrap_content":
            dim = self.res.resolve_dimen(h)
            if dim:
                s["height"] = dim
                s["flex-shrink"] = "0"

        # Padding
        pad = self.res.resolve_dimen(attr(el, "padding"))
        if pad:
            s["padding"] = pad
        pad_h = self.res.resolve_dimen(attr(el, "paddingHorizontal"))
        pad_v = self.res.resolve_dimen(attr(el, "paddingVertical"))
        if pad_h:
            s["padding-left"] = pad_h
            s["padding-right"] = pad_h
        if pad_v:
            s["padding-top"] = pad_v
            s["padding-bottom"] = pad_v
        for side, css_side in [
            ("paddingStart", "padding-left"),
            ("paddingLeft", "padding-left"),
            ("paddingEnd", "padding-right"),
            ("paddingRight", "padding-right"),
            ("paddingTop", "padding-top"),
            ("paddingBottom", "padding-bottom"),
        ]:
            d = self.res.resolve_dimen(attr(el, side))
            if d:
                s[css_side] = d

        # Margin
        mar = self.res.resolve_dimen(attr(el, "layout_margin"))
        if mar:
            s["margin"] = mar
        for side, css_side in [
            ("layout_marginStart", "margin-left"),
            ("layout_marginLeft", "margin-left"),
            ("layout_marginEnd", "margin-right"),
            ("layout_marginRight", "margin-right"),
            ("layout_marginTop", "margin-top"),
            ("layout_marginBottom", "margin-bottom"),
        ]:
            d = self.res.resolve_dimen(attr(el, side))
            if d:
                s[css_side] = d

        # Background & text color
        bg = self.res.resolve_color(attr(el, "background"))
        if bg:
            s["background"] = bg
        tc = self.res.resolve_color(attr(el, "textColor"))
        if tc:
            s["color"] = tc

        ts = self.res.resolve_dimen(attr(el, "textSize"))
        if ts:
            s["font-size"] = ts

        if attr(el, "textStyle") == "bold":
            s["font-weight"] = "600"

        vis = attr(el, "visibility")
        if vis == "gone":
            classes.append("vis-gone")
        elif vis == "invisible":
            s["visibility"] = "hidden"

        return s, classes

    def render_node(self, el: ET.Element, parent_tag: Optional[str], parent_orient: str) -> str:
        short_tag = el.tag.split(".")[-1]
        node_id = clean_id(attr(el, "id"))
        nav_target = self.nav_scanner.click_to_fragment.get(node_id) if (self.nav_scanner and node_id) else None
        nav_attrs = ""
        nav_cls = ""
        if nav_target:
            frag_name, target_layout = nav_target
            nav_cls = " nav-fragment-link"
            nav_attrs = (
                f' onclick="openLayout(\'{html.escape(target_layout)}\')"'
                f' title="#{html.escape(node_id)} → {html.escape(frag_name)} ({html.escape(target_layout)}.xml)"'
            )
        elif node_id:
            nav_attrs = f' title="#{html.escape(node_id)}"'

        id_attr = f' data-id="{html.escape(node_id)}"{nav_attrs}' if node_id else ""
        s, classes = self._box_styles(el, parent_tag, parent_orient)
        if nav_cls:
            classes.append(nav_cls.strip())

        # Containers
        if short_tag in ("LinearLayout", "ConstraintLayout", "FrameLayout", "RelativeLayout", "NestedScrollView", "ScrollView"):
            orient = "vertical"
            if short_tag == "LinearLayout":
                orient = attr(el, "orientation") or "horizontal"
            s["display"] = "flex"
            s["flex-direction"] = "column" if orient == "vertical" else "row"

            grav = attr(el, "gravity") or ""
            if "center_vertical" in grav:
                if orient == "horizontal":
                    s["align-items"] = "center"
                else:
                    s["justify-content"] = "center"
            if "center_horizontal" in grav:
                if orient == "vertical":
                    s["align-items"] = "center"
                else:
                    s["justify-content"] = "center"
            if "center" == grav.strip():
                s["align-items"] = "center"
                s["justify-content"] = "center"

            if short_tag in ("NestedScrollView", "ScrollView"):
                s["overflow-y"] = "auto"

            children_html = "".join(self.render_node(c, short_tag, orient) for c in el)
            cls = f' class="{" ".join(classes)}"' if classes else ""
            return f'<div{id_attr}{cls} style="{style_str(s)}">{children_html}</div>'

        if short_tag == "TabLayout":
            tabs = []
            for idx, child in enumerate(el):
                if child.tag.split(".")[-1] == "TabItem":
                    t_text = self.res.resolve_text(attr(child, "text")) or f"Tab {idx + 1}"
                    active_cls = " active" if idx == 0 else ""
                    tabs.append(f'<div class="md-tab{active_cls}">{html.escape(t_text)}</div>')
            cls = f' class="md-tabs {" ".join(classes)}"'
            return f'<div{id_attr}{cls} style="{style_str(s)}">{"".join(tabs)}</div>'

        if short_tag in ("Button", "MaterialButton"):
            btn_style = el.attrib.get("style", "") or ""
            variant = "md-btn-filled"
            if "TextButton" in btn_style:
                variant = "md-btn-text"
            elif "TonalButton" in btn_style:
                variant = "md-btn-tonal"
            elif "Outlined" in btn_style or "outlined" in btn_style.lower():
                variant = "md-btn-outlined"
            text = self.res.resolve_text(attr(el, "text")) or "Button"
            cls = f' class="md-btn {variant} {" ".join(classes)}"'
            return f'<button{id_attr}{cls} style="{style_str(s)}">{html.escape(text)}</button>'

        if short_tag == "CheckBox":
            text = self.res.resolve_text(attr(el, "text"))
            cls = f' class="md-checkbox {" ".join(classes)}"'
            label_span = f"<span>{html.escape(text)}</span>" if text else ""
            return f'<label{id_attr}{cls} style="{style_str(s)}"><input type="checkbox" />{label_span}</label>'

        if short_tag == "TextView":
            text = self.res.resolve_text(attr(el, "text")) or self.res.resolve_text(attr(el, "text", TOOLS_NS)) or (node_id or "TextView")
            cls = f' class="md-text {" ".join(classes)}"'
            return f'<div{id_attr}{cls} style="{style_str(s)}">{html.escape(text)}</div>'

        if short_tag in ("EditText", "TextInputEditText"):
            hint = self.res.resolve_text(attr(el, "hint")) or "Input..."
            cls = f' class="md-input {" ".join(classes)}"'
            return f'<input{id_attr}{cls} type="text" placeholder="{html.escape(hint)}" style="{style_str(s)}" />'

        if short_tag == "TextInputLayout":
            hint = self.res.resolve_text(attr(el, "hint")) or ""
            inner_html = "".join(self.render_node(c, short_tag, "vertical") for c in el)
            cls = f' class="md-text-input-layout {" ".join(classes)}"'
            label = f'<span class="md-input-label">{html.escape(hint)}</span>' if hint else ""
            return f'<div{id_attr}{cls} style="{style_str(s)}">{label}{inner_html}</div>'

        if short_tag == "ImageButton":
            svg = self.res.resolve_drawable_svg(attr(el, "src")) or "<span>⋮</span>"
            cls = f' class="md-icon-btn {" ".join(classes)}"'
            return f'<button{id_attr}{cls} style="{style_str(s)}">{svg}</button>'

        if short_tag == "ImageView":
            svg = self.res.resolve_drawable_svg(attr(el, "src")) or '<div class="md-img-placeholder">IMG</div>'
            cls = f' class="{" ".join(classes)}"'
            return f'<div{id_attr}{cls} style="{style_str(s)}">{svg}</div>'

        if short_tag == "RecyclerView":
            sample_item = self.res.res_dir / "layout" / "item_running_package.xml"
            items_html = ""
            if sample_item.is_file() and ("running" in node_id.lower() or "package" in node_id.lower()):
                item_markup = self.render_file(sample_item)
                items_html = item_markup * 5
            else:
                items_html = (
                    '<div class="md-rv-placeholder">RecyclerView: '
                    + html.escape(node_id or "items")
                    + "</div>"
                ) * 4
            s["overflow-y"] = "auto"
            cls = f' class="md-rv {" ".join(classes)}"'
            return f'<div{id_attr}{cls} style="{style_str(s)}">{items_html}</div>'

        if short_tag == "View":
            cls = f' class="{" ".join(classes)}"'
            return f'<div{id_attr}{cls} style="{style_str(s)}"></div>'

        # Fallback for any other widget
        cls = f' class="md-unknown {" ".join(classes)}"'
        return f'<div{id_attr}{cls} style="{style_str(s)}">&lt;{html.escape(short_tag)}&gt;</div>'


HTML_TEMPLATE = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>Android XML Layout Preview</title>
<style>
  :root {
    --md-surface: #fef7ff;
    --md-on-surface: #1d1b20;
    --md-on-surface-variant: #49454f;
    --md-outline-variant: #cac4d0;
    --md-primary: #6750a4;
    --md-on-primary: #ffffff;
    --md-secondary-container: #e8def8;
    --md-on-secondary-container: #1d192b;
    --md-error: #b3261e;
  }
  body.dark {
    --md-surface: #141218;
    --md-on-surface: #e6e0e9;
    --md-on-surface-variant: #cac4d0;
    --md-outline-variant: #49454f;
    --md-primary: #d0bcff;
    --md-on-primary: #381e72;
    --md-secondary-container: #4a4458;
    --md-on-secondary-container: #e8def8;
    --md-error: #f2b8b5;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    font-family: Roboto, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
    background: #1e1e24;
    color: #eee;
    display: flex;
    height: 100vh;
  }
  .sidebar {
    width: 260px;
    background: #25252d;
    border-right: 1px solid #353540;
    display: flex;
    flex-direction: column;
    padding: 14px;
    gap: 10px;
    overflow-y: auto;
  }
  .sidebar h2 { margin: 0 0 6px; font-size: 14px; text-transform: uppercase; letter-spacing: .06em; color: #aaa; }
  .layout-btn {
    text-align: left;
    background: transparent;
    color: #ddd;
    border: 1px solid transparent;
    padding: 8px 10px;
    border-radius: 8px;
    cursor: pointer;
    font-size: 13px;
  }
  .layout-btn:hover { background: #32323d; }
  .layout-btn.active { background: #4f378b; color: #fff; border-color: #d0bcff44; }
  .controls {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding-bottom: 10px;
    border-bottom: 1px solid #353540;
    font-size: 13px;
  }
  .controls label { display: flex; align-items: center; gap: 8px; cursor: pointer; }
  .stage {
    flex: 1;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 20px;
    overflow: auto;
  }
  .phone {
    width: 390px;
    height: 820px;
    background: var(--md-surface);
    color: var(--md-on-surface);
    border-radius: 28px;
    border: 8px solid #111;
    box-shadow: 0 20px 50px rgba(0,0,0,.5);
    overflow: hidden;
    display: flex;
    flex-direction: column;
  }
  .status-bar {
    height: 26px;
    padding: 0 18px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 11px;
    opacity: .7;
    background: var(--md-surface);
    flex-shrink: 0;
  }
  .screen {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
    overflow: auto;
  }
  .vis-gone { display: none !important; }
  body.show-gone .vis-gone {
    display: flex !important;
    outline: 1px dashed #ff9800;
    opacity: .78;
  }
  .nav-fragment-link {
    cursor: pointer !important;
    outline: 2px solid #4caf50 !important;
    outline-offset: 2px;
  }
  .nav-links-list {
    font-size: 12px;
    color: #bbb;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }
  .md-tabs {
    display: flex;
    border-bottom: 1px solid var(--md-outline-variant);
    background: var(--md-surface);
    flex-shrink: 0;
  }
  .md-tab {
    flex: 1;
    text-align: center;
    padding: 12px 8px;
    font-size: 13px;
    font-weight: 500;
    color: var(--md-on-surface-variant);
    border-bottom: 2px solid transparent;
    cursor: pointer;
  }
  .md-tab.active {
    color: var(--md-primary);
    border-bottom-color: var(--md-primary);
  }
  .md-btn {
    border: none;
    border-radius: 20px;
    padding: 8px 14px;
    font-size: 13px;
    font-weight: 500;
    cursor: pointer;
    font-family: inherit;
    flex-shrink: 0;
  }
  .md-btn-filled { background: var(--md-primary); color: var(--md-on-primary); }
  .md-btn-tonal { background: var(--md-secondary-container); color: var(--md-on-secondary-container); }
  .md-btn-text { background: transparent; color: var(--md-primary); padding: 6px 8px; }
  .md-btn-outlined { background: transparent; color: var(--md-primary); border: 1px solid var(--md-outline-variant); }
  .md-checkbox { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; font-size: 14px; }
  .md-checkbox input { width: 16px; height: 16px; accent-color: var(--md-primary); }
  .md-text-input-layout {
    position: relative;
    border: 1px solid var(--md-outline-variant);
    border-radius: 6px;
    padding: 6px 10px;
    display: flex;
    flex-direction: column;
  }
  .md-input-label { font-size: 10px; color: var(--md-on-surface-variant); }
  .md-input {
    border: none;
    outline: none;
    background: transparent;
    color: var(--md-on-surface);
    width: 100%;
    padding: 2px 0;
  }
  .md-icon-btn {
    background: transparent;
    border: none;
    color: var(--md-on-surface-variant);
    display: inline-flex;
    align-items: center;
    justify-content: center;
    cursor: pointer;
    border-radius: 50%;
  }
  .md-rv-placeholder {
    padding: 14px;
    margin: 6px 0;
    border: 1px dashed var(--md-outline-variant);
    border-radius: 8px;
    font-size: 12px;
    color: var(--md-on-surface-variant);
  }
</style>
</head>
<body>
  <aside class="sidebar">
    <h2>Preview Options</h2>
    <div class="controls">
      <label><input type="checkbox" id="toggleDark" /> Dark theme</label>
      <label><input type="checkbox" id="toggleGone" /> Show visibility="gone"</label>
      <button class="layout-btn" onclick="location.reload()">↻ Reload XML</button>
    </div>
    <h2>Layouts</h2>
    __SIDEBAR_ITEMS__
    <h2>Fragment Clicks</h2>
    <div class="nav-links-list">__FRAGMENT_LINKS__</div>
  </aside>
  <main class="stage">
    <div class="phone">
      <div class="status-bar"><span>9:41</span><span>5G • 100%</span></div>
      <div class="screen">__CONTENT__</div>
    </div>
  </main>
<script>
  const dark = document.getElementById('toggleDark');
  const gone = document.getElementById('toggleGone');
  dark.checked = localStorage.getItem('pv_dark') === '1';
  gone.checked = localStorage.getItem('pv_gone') === '1';
  document.body.classList.toggle('dark', dark.checked);
  document.body.classList.toggle('show-gone', gone.checked);
  dark.onchange = () => {
    localStorage.setItem('pv_dark', dark.checked ? '1' : '0');
    document.body.classList.toggle('dark', dark.checked);
  };
  gone.onchange = () => {
    localStorage.setItem('pv_gone', gone.checked ? '1' : '0');
    document.body.classList.toggle('show-gone', gone.checked);
  };
  function openLayout(name) {
    const url = new URL(location.href);
    url.searchParams.set('layout', name);
    location.href = url.toString();
  }
</script>
</body>
</html>
"""


def build_html(res_dir: Path, layout_name: str, src_dir: Optional[Path] = None) -> str:
    res = ResourceResolver(res_dir)
    if src_dir is None:
        src_dir = res_dir.parent / "java"
    nav_scanner = FragmentNavigationScanner(src_dir, res_dir) if src_dir.is_dir() else None
    renderer = LayoutRenderer(res, nav_scanner)
    layout_dir = res_dir / "layout"
    layouts = sorted(p.stem for p in layout_dir.glob("*.xml"))
    if layout_name not in layouts and layouts:
        layout_name = layouts[0]

    target_xml = layout_dir / f"{layout_name}.xml"
    rendered = renderer.render_file(target_xml) if target_xml.is_file() else "<p>No layout found</p>"

    sidebar_items = []
    for name in layouts:
        cls = "layout-btn active" if name == layout_name else "layout-btn"
        sidebar_items.append(
            f'<button class="{cls}" onclick="openLayout(\'{html.escape(name)}\')">{html.escape(name)}.xml</button>'
        )

    if nav_scanner and nav_scanner.click_to_fragment:
        frag_links = [
            f'<button class="layout-btn" onclick="openLayout(\'{html.escape(t_layout)}\')">'
            f'#{html.escape(vid)} → {html.escape(frag)} ({html.escape(t_layout)}.xml)</button>'
            for vid, (frag, t_layout) in sorted(nav_scanner.click_to_fragment.items())
        ]
        frag_links_html = "\n    ".join(frag_links)
    else:
        frag_links_html = "<span>No fragment click listeners found</span>"

    return (
        HTML_TEMPLATE.replace("__SIDEBAR_ITEMS__", "\n    ".join(sidebar_items))
        .replace("__FRAGMENT_LINKS__", frag_links_html)
        .replace("__CONTENT__", rendered)
    )


def main() -> None:
    parser = argparse.ArgumentParser(description="Preview Android XML layouts in browser")
    parser.add_argument("layout", nargs="?", help="Layout name or path to .xml file")
    parser.add_argument("--res", default="app/src/main/res", help="Path to res directory")
    parser.add_argument("--out", help="Write standalone HTML file instead of starting a server")
    parser.add_argument("--port", type=int, default=8765, help="HTTP server port")
    args = parser.parse_args()

    res_dir = Path(args.res).resolve()
    default_layout = "fragment_running_packages"
    if args.layout:
        p = Path(args.layout)
        default_layout = p.stem

    if args.out:
        out_path = Path(args.out)
        out_path.write_text(build_html(res_dir, default_layout), encoding="utf-8")
        print(f"Wrote preview to {out_path}")
        return

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            from urllib.parse import parse_qs, urlparse
            qs = parse_qs(urlparse(self.path).query)
            name = qs.get("layout", [default_layout])[0]
            body = build_html(res_dir, name).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, format: str, *args: object) -> None:
            pass

    class ReusableTCPServer(socketserver.TCPServer):
        allow_reuse_address = True

    port = args.port
    httpd = None
    for candidate in range(args.port, args.port + 20):
        try:
            httpd = ReusableTCPServer(("", candidate), Handler)
            port = candidate
            break
        except OSError:
            continue

    if httpd is None:
        raise RuntimeError(f"No free port found in range {args.port}-{args.port + 19}")

    url = f"http://localhost:{port}/?layout={default_layout}"
    print(f"Serving Android XML preview at {url} (Ctrl+C to stop)")
    webbrowser.open(url)
    with httpd:
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            print("\nStopped.")


if __name__ == "__main__":
    main()
