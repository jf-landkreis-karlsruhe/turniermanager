import 'dart:html' as html;

import 'package:flutter/material.dart';

Widget createSetupFrame(String path) {
  return HtmlElementView.fromTagName(
    tagName: 'iframe',
    onElementCreated: (element) {
      (element as html.IFrameElement)
        ..src = path
        ..title = 'Admin-Oberfläche'
        ..style.border = 'none'
        ..style.width = '100%'
        ..style.height = '100%';
    },
  );
}
