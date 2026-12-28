<?php

function f() {
  eval($a);    // Noncompliant {{Make sure that this dynamic injection or execution of code is safe.}}
//^^^^
  eval('return ' . $_GET['x'] . ';'); // Noncompliant
  eval("return $x;"); // Noncompliant
  eval("return {$x};"); // Noncompliant
  eval('a();' . 'b();' . $c); // Noncompliant
  eval($c . 'a();'); // Noncompliant
  eval(CODE); // Noncompliant
  eval(build()); // Noncompliant
  eval(<<<PHP
return $x;
PHP
  ); // Noncompliant@-3

  eval('');
  eval("return 1;");
  eval("return \$x;");
  eval('a();' . "b();" . 'c();');
  eval(('a();'));
  eval(<<<PHP
return 1;
PHP
  );
  eval(<<<'PHP'
return $x;
PHP
  );
  if (!function_exists('get_option')) {
    eval('function get_option($opt) { return $opt === "date_format" ? "Y-m-d" : "H:i"; }');
  }
}
